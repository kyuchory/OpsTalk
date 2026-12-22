package com.opstalk.agent.rag;

import com.opstalk.agent.config.PolicyProperties;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 정책 조각 검색 (docs/08 9.3, docs/ai-eval.md).
 *
 * <ul>
 *   <li>{@link Mode#VECTOR}: 임베딩 유사도만. 기준({@code similarity-threshold})보다 먼 조각은 버림
 *   <li>{@link Mode#HYBRID}: 임베딩 순위와 글자 일치(BM25) 순위를 RRF 로 합침. 임베딩 기준을 넘거나 질문 낱말을 충분히 담은 조각만 남김
 *   <li>{@link Mode#HYBRID_RERANK}: 하이브리드 상위 후보를 LLM 이 다시 고름 (검색마다 채팅 요청 1번)
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class PolicySearch {

    public enum Mode {
        VECTOR,
        HYBRID,
        HYBRID_RERANK
    }

    /**
     * @param score 임베딩 유사도 (0~1). 모드와 관계없이 같은 값이라 출처의 신뢰도를 비교할 수 있음
     */
    public record Hit(String docId, String title, String section, String content, double score) {}

    /** RRF 상수. 순위가 1~2 차이일 때 너무 크게 갈리지 않게 하는 보통 값 */
    private static final int RRF_K = 60;

    private final VectorStore vectorStore;
    private final JdbcTemplate jdbc;
    private final PolicyProperties properties;
    private final PolicyReranker reranker;

    public List<Hit> search(String question) {
        return search(question, properties.searchMode());
    }

    public List<Hit> search(String question, Mode mode) {
        return switch (mode) {
            case VECTOR -> vector(question);
            case HYBRID ->
                    hybrid(question).stream()
                            .filter(Candidate::passes)
                            .limit(properties.topK())
                            .map(Candidate::hit)
                            .toList();
            case HYBRID_RERANK -> rerank(question);
        };
    }

    private List<Hit> vector(String question) {
        List<Document> found =
                vectorStore.similaritySearch(
                        SearchRequest.builder()
                                .query(question)
                                .topK(properties.topK())
                                .similarityThreshold(properties.similarityThreshold())
                                .build());
        return found == null
                ? List.of()
                : found.stream().map(d -> toHit(d.getText(), d.getMetadata(), score(d))).toList();
    }

    private List<Hit> rerank(String question) {
        List<Candidate> candidates =
                hybrid(question).stream().limit(properties.rerankCandidates()).toList();
        if (candidates.isEmpty()) {
            return List.of();
        }
        List<Integer> chosen =
                reranker.choose(question, candidates.stream().map(Candidate::hit).toList());
        if (chosen == null) {
            // LLM 실패: 하이브리드 결과로 대신함
            return candidates.stream()
                    .filter(Candidate::passes)
                    .limit(properties.topK())
                    .map(Candidate::hit)
                    .toList();
        }
        return chosen.stream().limit(properties.topK()).map(i -> candidates.get(i).hit()).toList();
    }

    /** 모든 조각을 RRF 점수 순서로 (통과 여부 표시). 검색과 평가(docs/ai-eval.md)가 같이 씀 */
    public List<Candidate> hybrid(String question) {
        List<Chunk> chunks =
                jdbc.query(
                        "SELECT id::text AS id, content, metadata::text AS metadata FROM"
                                + " vector_store",
                        (rs, i) ->
                                new Chunk(
                                        rs.getString("id"),
                                        rs.getString("content"),
                                        rs.getString("metadata")));
        if (chunks.isEmpty()) {
            return List.of();
        }
        List<Document> byVector =
                vectorStore.similaritySearch(
                        SearchRequest.builder()
                                .query(question)
                                .topK(chunks.size())
                                .similarityThreshold(0)
                                .build());
        Map<String, Integer> vectorRank = new HashMap<>();
        Map<String, Document> vectorDoc = new HashMap<>();
        for (int i = 0; i < byVector.size(); i++) {
            vectorRank.put(byVector.get(i).getId(), i + 1);
            vectorDoc.put(byVector.get(i).getId(), byVector.get(i));
        }

        List<KeywordScorer.Score> keyword =
                KeywordScorer.score(question, chunks.stream().map(Chunk::content).toList());
        List<Integer> keywordOrder = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            keywordOrder.add(i);
        }
        keywordOrder.sort(
                Comparator.comparingDouble((Integer i) -> keyword.get(i).bm25()).reversed());
        Map<Integer, Integer> keywordRank = new HashMap<>();
        for (int r = 0; r < keywordOrder.size(); r++) {
            if (keyword.get(keywordOrder.get(r)).bm25() > 0) {
                keywordRank.put(keywordOrder.get(r), r + 1);
            }
        }

        List<Candidate> out = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            Chunk c = chunks.get(i);
            Document d = vectorDoc.get(c.id());
            if (d == null) {
                continue;
            }
            double vectorScore = score(d);
            double rrf = 1.0 / (RRF_K + vectorRank.get(c.id()));
            if (keywordRank.containsKey(i)) {
                rrf += 1.0 / (RRF_K + keywordRank.get(i));
            }
            boolean passes =
                    vectorScore >= properties.similarityThreshold()
                            || keyword.get(i).coverage() >= properties.keywordMinCoverage();
            out.add(new Candidate(toHit(d.getText(), d.getMetadata(), vectorScore), rrf, passes));
        }
        out.sort(Comparator.comparingDouble(Candidate::rrf).reversed());
        return out;
    }

    /**
     * @param rrf 임베딩 순위와 글자 일치 순위를 합친 점수
     * @param passes 임베딩 기준을 넘거나 질문 낱말을 충분히 담음
     */
    public record Candidate(Hit hit, double rrf, boolean passes) {}

    private record Chunk(String id, String content, String metadata) {}

    private static double score(Document d) {
        return d.getScore() == null ? 0 : Math.round(d.getScore() * 1000) / 1000.0;
    }

    private static Hit toHit(String text, Map<String, Object> meta, double score) {
        return new Hit(
                String.valueOf(meta.get(PolicyIngestor.DOC_ID)),
                String.valueOf(meta.get(PolicyIngestor.TITLE)),
                String.valueOf(meta.get(PolicyIngestor.SECTION)),
                text,
                score);
    }
}
