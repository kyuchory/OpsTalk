package com.opstalk.agent.tools;

import static org.assertj.core.api.Assumptions.assumeThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.opstalk.agent.PostgresTestContainer;
import com.opstalk.agent.config.PolicyProperties;
import com.opstalk.agent.rag.PolicySearch;
import com.opstalk.agent.rag.PolicySearch.Hit;
import com.opstalk.agent.rag.PolicySearch.Mode;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.yaml.snakeyaml.Yaml;

/**
 * 정책 검색(RAG) 평가 (docs/ai-eval.md). 실제 임베딩 모델로 시드 문서를 적재하고 {@code ai-eval/rag-questions.yml} 의 질문마다
 * 검색 방식({@link Mode})별로 정답 섹션의 순위를 잰다.
 *
 * <p>평소 빌드·CI 에서는 빠진다 ({@code ai-eval} 태그). 실행: {@code ./ai-eval/run.sh rag}. 방식은 시스템 속성 {@code
 * aiEval.modes}(기본 전부). 요청 수: 질문마다 임베딩 약 4번 + 재순위 채팅 1번.
 */
@Tag("ai-eval")
@SpringBootTest(
        properties = {
            "agent.policy.seed=true",
            "spring.ai.openai.api-key=${OPENAI_API_KEY:}",
            "spring.ai.retry.max-attempts=3"
        })
@Import(PostgresTestContainer.class)
@ActiveProfiles("test")
class PolicySearchEval {

    private static final Pattern DOC_NO = Pattern.compile("policy-(\\d+)");
    private static final Pattern SECTION_NO = Pattern.compile("^(\\d+)\\.");

    @Autowired VectorStore vectorStore;
    @Autowired PolicySearch policySearch;
    @Autowired PolicyProperties properties;

    @Test
    void 정책_검색_평가() throws IOException {
        assumeThat(System.getenv("OPENAI_API_KEY")).as("OPENAI_API_KEY 가 있어야 실행").isNotBlank();

        Path dir = Path.of(System.getProperty("aiEval.dir", "../ai-eval"));
        List<Map<String, Object>> questions = load(dir.resolve("rag-questions.yml"));
        List<Mode> modes =
                Arrays.stream(
                                System.getProperty("aiEval.modes", "VECTOR,HYBRID,HYBRID_RERANK")
                                        .split(","))
                        .map(String::strip)
                        .map(Mode::valueOf)
                        .toList();

        Map<String, Object> summaries = new LinkedHashMap<>();
        Map<String, Object> details = new LinkedHashMap<>();
        StringBuilder report = new StringBuilder("\n== 정책 검색 평가 ==\n");
        for (Mode mode : modes) {
            List<Map<String, Object>> rows = new ArrayList<>();
            for (Map<String, Object> q : questions) {
                rows.add(evaluate(q, mode));
            }
            Map<String, Object> summary = summarize(rows);
            summaries.put(mode.name(), summary);
            details.put(mode.name(), rows);
            report.append(report(mode, summary, rows));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("finishedAt", LocalDateTime.now().toString());
        out.put("topK", properties.topK());
        out.put("similarityThreshold", properties.similarityThreshold());
        out.put("keywordMinCoverage", properties.keywordMinCoverage());
        out.put("rerankCandidates", properties.rerankCandidates());
        out.put("summary", summaries);
        out.put("questions", details);

        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path file = dir.resolve("results").resolve("rag-" + stamp + ".json");
        Files.createDirectories(file.getParent());
        new ObjectMapper()
                .enable(SerializationFeature.INDENT_OUTPUT)
                .writeValue(file.toFile(), out);
        System.out.println(report);
        System.out.println("결과: " + file.toAbsolutePath().normalize());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> evaluate(Map<String, Object> q, Mode mode) {
        String question = (String) q.get("q");
        List<String> expect = (List<String>) q.get("expect");
        Set<String> accepted = new LinkedHashSet<>(expect);

        // 1) 전체 순위 (정답이 몇 위인지). 재순위는 LLM 이 고른 것만 있으므로 돌려준 목록이 곧 순위
        List<String> ranking = new ArrayList<>();
        List<Double> scores = new ArrayList<>();
        switch (mode) {
            case VECTOR -> {
                for (Document d :
                        vectorStore.similaritySearch(
                                SearchRequest.builder()
                                        .query(question)
                                        .topK(100)
                                        .similarityThreshold(0)
                                        .build())) {
                    add(
                            ranking,
                            scores,
                            sectionId(d.getMetadata().get("docId"), d.getMetadata().get("section")),
                            d.getScore());
                }
            }
            case HYBRID -> {
                for (PolicySearch.Candidate c : policySearch.hybrid(question)) {
                    add(
                            ranking,
                            scores,
                            sectionId(c.hit().docId(), c.hit().section()),
                            c.hit().score());
                }
            }
            case HYBRID_RERANK -> {}
        }

        // 2) 실제 검색 경로: search_policy 가 돌려주는 것
        long started = System.nanoTime();
        List<Hit> hits = policySearch.search(question, mode);
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        List<String> returned = hits.stream().map(h -> sectionId(h.docId(), h.section())).toList();
        if (mode == Mode.HYBRID_RERANK) {
            for (Hit h : hits) {
                add(ranking, scores, sectionId(h.docId(), h.section()), h.score());
            }
        }

        int rank = 0;
        for (int i = 0; i < ranking.size(); i++) {
            if (accepted.contains(ranking.get(i))) {
                rank = i + 1;
                break;
            }
        }

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", q.get("id"));
        row.put("type", q.get("type"));
        row.put("q", question);
        row.put("expect", expect);
        row.put("rank", rank);
        row.put("top1Score", scores.isEmpty() ? 0 : scores.get(0));
        row.put("top3", top(ranking, scores, 3));
        row.put("returned", returned);
        row.put("ms", elapsedMs);
        if (expect.isEmpty()) {
            row.put("pass", returned.isEmpty());
        } else {
            row.put("top1", !returned.isEmpty() && accepted.contains(returned.get(0)));
            row.put("hitK", returned.stream().anyMatch(accepted::contains));
            row.put("missed", returned.isEmpty());
        }
        return row;
    }

    private static void add(List<String> ranking, List<Double> scores, String id, Double score) {
        if (!ranking.contains(id)) {
            ranking.add(id);
            scores.add(round(score));
        }
    }

    private static Map<String, Object> summarize(List<Map<String, Object>> rows) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("전체", stats(rows));
        for (String type : List.of("A", "B", "C", "D", "E")) {
            summary.put(
                    type, stats(rows.stream().filter(r -> type.equals(r.get("type"))).toList()));
        }
        return summary;
    }

    private static Map<String, Object> stats(List<Map<String, Object>> rows) {
        List<Map<String, Object>> related =
                rows.stream().filter(r -> !((List<?>) r.get("expect")).isEmpty()).toList();
        List<Map<String, Object>> unrelated =
                rows.stream().filter(r -> ((List<?>) r.get("expect")).isEmpty()).toList();
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("문항", rows.size());
        s.put(
                "검색 ms(평균)",
                Math.round(rows.stream().mapToLong(r -> (long) r.get("ms")).average().orElse(0)));
        s.put(
                "검색 ms(p95)",
                rows.stream()
                        .mapToLong(r -> (long) r.get("ms"))
                        .sorted()
                        .skip(Math.max(0, (long) Math.ceil(rows.size() * 0.95) - 1))
                        .findFirst()
                        .orElse(0));
        if (!related.isEmpty()) {
            s.put("1위 정답률", ratio(related, "top1"));
            s.put("topK 안 정답률", ratio(related, "hitK"));
            s.put(
                    "MRR",
                    round(
                            related.stream()
                                    .mapToDouble(
                                            r ->
                                                    (int) r.get("rank") == 0
                                                            ? 0
                                                            : 1.0 / (int) r.get("rank"))
                                    .average()
                                    .orElse(0)));
            s.put("관련인데 근거 없음", related.stream().filter(r -> (boolean) r.get("missed")).count());
        }
        if (!unrelated.isEmpty()) {
            s.put("무관 거르기", ratio(unrelated, "pass"));
        }
        return s;
    }

    private static String report(
            Mode mode, Map<String, Object> summary, List<Map<String, Object>> rows) {
        StringBuilder sb = new StringBuilder("\n[" + mode + "]\n");
        summary.forEach((k, v) -> sb.append(String.format("%-4s %s%n", k, v)));
        sb.append("-- 틀린 문항 --\n");
        for (Map<String, Object> r : rows) {
            boolean ok = r.containsKey("pass") ? (boolean) r.get("pass") : (boolean) r.get("top1");
            if (!ok) {
                sb.append(
                        String.format(
                                "%3s %s %-30s 정답 %s 순위 %s 받은 것 %s 상위 %s%n",
                                r.get("id"),
                                r.get("type"),
                                r.get("q"),
                                r.get("expect"),
                                r.get("rank"),
                                r.get("returned"),
                                r.get("top3")));
            }
        }
        return sb.toString();
    }

    private static double ratio(List<Map<String, Object>> rows, String key) {
        return round(
                rows.stream().filter(r -> (boolean) r.get(key)).count() / (double) rows.size());
    }

    private static List<String> top(List<String> ranking, List<Double> scores, int n) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Math.min(n, ranking.size()); i++) {
            out.add(ranking.get(i) + " " + scores.get(i));
        }
        return out;
    }

    /** "policy-01" + "3. 재처리 우선순위" → "01-3" */
    static String sectionId(Object docId, Object section) {
        Matcher doc = DOC_NO.matcher(String.valueOf(docId));
        Matcher sec = SECTION_NO.matcher(String.valueOf(section));
        return (doc.find() ? doc.group(1) : String.valueOf(docId))
                + "-"
                + (sec.find() ? sec.group(1) : String.valueOf(section));
    }

    private static double round(Double v) {
        return v == null ? 0 : Math.round(v * 1000) / 1000.0;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> load(Path file) throws IOException {
        try (Reader reader = Files.newBufferedReader(file)) {
            return (List<Map<String, Object>>) new Yaml().load(reader);
        }
    }
}
