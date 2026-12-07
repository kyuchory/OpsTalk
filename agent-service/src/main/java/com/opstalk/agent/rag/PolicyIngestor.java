package com.opstalk.agent.rag;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;

/**
 * 정책 문서 적재 (docs/08 9.2): 섹션 분할 → 긴 섹션은 토큰 분할 → 임베딩(OpenAI) → vector_store.
 *
 * <p>같은 docId 로 다시 올리면 기존 조각을 지우고 새로 넣습니다. 원본 표와 조각을 한 트랜잭션에서 바꾸므로, 임베딩 호출이 실패하면 둘 다 그대로입니다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PolicyIngestor {

    /** 메타데이터 키. search_policy 가 출처로, 확인 카드 basis(source, section)로 씁니다 */
    public static final String DOC_ID = "docId";

    public static final String TITLE = "title";
    public static final String SECTION = "section";

    /** 조각 400토큰. 정책 섹션은 대부분 이보다 짧아 섹션 하나가 조각 하나 */
    private static final TokenTextSplitter SPLITTER =
            new TokenTextSplitter(400, 100, 5, 10_000, true);

    private final VectorStore vectorStore;
    private final PolicyDocumentRepository docs;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    /** 등록·수정. 조각 수를 돌려줍니다 */
    @Transactional
    public PolicyDocument upsert(String docId, String title, String contentMd) {
        // 같은 문서를 동시에 올리면 조각이 섞이므로 docId 단위로 줄 세움 (트랜잭션 끝에 풀림)
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtext(?))", Object.class, docId);
        deleteChunks(docId);

        List<Document> sections =
                MarkdownSections.split(title, contentMd).stream()
                        .map(
                                s ->
                                        new Document(
                                                s.body(),
                                                Map.of(
                                                        DOC_ID,
                                                        docId,
                                                        TITLE,
                                                        title,
                                                        SECTION,
                                                        s.heading())))
                        .toList();
        List<Document> chunks = SPLITTER.apply(sections);
        try {
            vectorStore.add(chunks); // 임베딩(OpenAI) 계산 + 저장
        } catch (TransientAiException | NonTransientAiException | RestClientException e) {
            log.warn("정책 문서 임베딩 실패 docId={} cause={}", docId, e.toString());
            throw new EmbeddingUnavailableException();
        }

        Instant now = clock.instant();
        PolicyDocument doc =
                docs.findById(docId)
                        .map(
                                d -> {
                                    d.replace(title, contentMd, chunks.size(), now);
                                    return d;
                                })
                        .orElseGet(
                                () ->
                                        docs.save(
                                                PolicyDocument.create(
                                                        docId,
                                                        title,
                                                        contentMd,
                                                        chunks.size(),
                                                        now)));
        log.info("정책 문서 적재 docId={} sections={} chunks={}", docId, sections.size(), chunks.size());
        return doc;
    }

    /** 문서와 조각 삭제. 없는 문서여도 성공 */
    @Transactional
    public void delete(String docId) {
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtext(?))", Object.class, docId);
        deleteChunks(docId);
        docs.deleteById(docId);
        log.info("정책 문서 삭제 docId={}", docId);
    }

    private void deleteChunks(String docId) {
        vectorStore.delete(new FilterExpressionBuilder().eq(DOC_ID, docId).build());
    }
}
