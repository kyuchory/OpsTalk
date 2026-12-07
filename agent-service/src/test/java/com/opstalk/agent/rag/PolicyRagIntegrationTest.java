package com.opstalk.agent.rag;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.agent.FakeOpenAiApi;
import com.opstalk.agent.PostgresTestContainer;
import com.opstalk.agent.chat.FakeChatStreamSink;
import com.opstalk.agent.tools.PolicyTools;
import com.opstalk.agent.tools.PolicyTools.PolicyHit;
import com.opstalk.agent.tools.ToolResults;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 정책 문서 RAG (docs/08 9장, docs/06 6장). 24 완료 기준: "재처리 순서" 검색 → policy-01 3장 상위.
 *
 * <p>임베딩은 {@link FakeOpenAiApi} 의 글자 바이그램 벡터입니다. 의미 검색 품질은 실제 OpenAI 로 따로 확인하고, 여기서는
 * 분할·메타데이터·적재·검색· 재적재·삭제 흐름을 확인합니다.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "agent.policy.seed=true")
@Import(PostgresTestContainer.class)
@ActiveProfiles("test")
class PolicyRagIntegrationTest {

    static final long OPERATOR = 1L;
    static final String TEST_DOC = "policy-99";

    static final FakeOpenAiApi llm = new FakeOpenAiApi();

    @DynamicPropertySource
    static void llmUrl(DynamicPropertyRegistry registry) {
        registry.add("spring.ai.openai.base-url", llm::baseUrl);
    }

    @AfterAll
    static void stop() {
        llm.stop();
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper objectMapper;
    @Autowired PolicyTools policyTools;

    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    final FakeChatStreamSink sink = new FakeChatStreamSink();

    @BeforeEach
    void reset() {
        llm.reset();
        jdbc.update("DELETE FROM vector_store WHERE metadata::jsonb ->> 'docId' = ?", TEST_DOC);
        jdbc.update("DELETE FROM policy_document WHERE doc_id = ?", TEST_DOC);
    }

    // ---- 시드·검색 ----

    @Test
    void 기동하면_시드_정책_문서_5개를_섹션_단위로_적재한다() throws Exception {
        // then: 원본 5개
        JsonNode list = getJson("/agent/policies");
        assertThat(list).hasSize(5);
        assertThat(list.get(0).get("docId").asText()).isEqualTo("policy-01");
        assertThat(list.get(0).get("title").asText()).isEqualTo("재고 부족 처리 기준");
        assertThat(list.get(0).get("chunkCount").asInt()).isEqualTo(4);
        assertThat(list.get(0).get("contentMd").isNull()).isTrue(); // 목록에는 본문 없음

        // then: 조각마다 문서·섹션 메타데이터, 조각 수는 원본 표와 같음
        Integer chunks = jdbc.queryForObject("SELECT count(*) FROM vector_store", Integer.class);
        Integer recorded =
                jdbc.queryForObject("SELECT sum(chunk_count) FROM policy_document", Integer.class);
        assertThat(chunks).isEqualTo(recorded);
        List<String> sections =
                jdbc.queryForList(
                        "SELECT metadata::jsonb ->> 'section' FROM vector_store"
                                + " WHERE metadata::jsonb ->> 'docId' = 'policy-01'"
                                + " ORDER BY metadata::jsonb ->> 'section'",
                        String.class);
        assertThat(sections).containsExactly("1. 보류", "2. 재처리 시점", "3. 재처리 우선순위", "4. 장기 보류");
    }

    @Test
    void 재처리_순서를_검색하면_재고_부족_처리_기준_3장이_상위에_나온다() {
        // when
        Object result = policyTools.searchPolicy("보류 주문 재처리 순서는?", sink.toolContext());

        // then: 가짜 임베딩은 글자 겹침이라 1위 섹션까지는 보장하지 않음 (의미 순위는 실제 OpenAI 로 확인, 08 9.3)
        @SuppressWarnings("unchecked")
        List<PolicyHit> hits = (List<PolicyHit>) result;
        assertThat(hits).isNotEmpty().hasSizeLessThanOrEqualTo(4);
        assertThat(hits.getFirst().docId()).isEqualTo("policy-01");
        PolicyHit priority =
                hits.stream()
                        .filter(h -> h.section().equals("3. 재처리 우선순위"))
                        .findFirst()
                        .orElseThrow();
        assertThat(priority.title()).isEqualTo("재고 부족 처리 기준");
        assertThat(priority.content()).contains("우선 거래처(PRIORITY) 주문을 먼저");
        assertThat(sink.toolsStarted).containsExactly("search_policy");
    }

    @Test
    void 관련_문서가_없으면_근거_없음을_알려준다() {
        // when
        Object result = policyTools.searchPolicy("내일 날씨 맑음? 우산 챙겨?", sink.toolContext());

        // then
        assertThat(result).isInstanceOf(ToolResults.NotFound.class);
    }

    @Test
    void 임베딩이_실패하면_검색_도구는_실패를_값으로_돌려준다() {
        // given
        llm.failEmbeddings();

        // when
        Object result = policyTools.searchPolicy("재처리 순서", sink.toolContext());

        // then
        assertThat(result).isInstanceOf(ToolResults.Failure.class);
        assertThat(sink.toolsEnded).containsExactly("search_policy");
    }

    // ---- 관리 API ----

    @Test
    void 같은_문서를_다시_올리면_기존_조각을_지우고_새로_적재한다() throws Exception {
        // given: 섹션 2개
        HttpResponse<String> first =
                put(TEST_DOC, "테스트 정책", "# 테스트 정책\n\n## 1. 가\n첫 규칙\n\n## 2. 나\n둘째 규칙", key());
        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(chunksOf(TEST_DOC)).isEqualTo(2);

        // when: 섹션 1개로 수정
        HttpResponse<String> second =
                put(TEST_DOC, "테스트 정책 v2", "# 테스트 정책 v2\n\n## 1. 다\n새 규칙", key());

        // then
        assertThat(second.statusCode()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(second.body());
        assertThat(body.get("chunkCount").asInt()).isEqualTo(1);
        assertThat(chunksOf(TEST_DOC)).isEqualTo(1);
        JsonNode doc = getJson("/agent/policies/" + TEST_DOC);
        assertThat(doc.get("title").asText()).isEqualTo("테스트 정책 v2");
        assertThat(doc.get("contentMd").asText()).contains("새 규칙");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT content FROM vector_store WHERE metadata::jsonb ->> 'docId'"
                                        + " = ?",
                                String.class,
                                TEST_DOC))
                .startsWith("테스트 정책 v2 > 1. 다");
    }

    @Test
    void 같은_멱등성_키로_다시_보내면_다시_임베딩하지_않고_처음_응답을_준다() throws Exception {
        // given
        String key = key();
        put(TEST_DOC, "테스트 정책", "# 테스트 정책\n\n## 1. 가\n규칙", key);
        int calls = llm.embeddingCalls();

        // when
        HttpResponse<String> again = put(TEST_DOC, "테스트 정책", "# 테스트 정책\n\n## 1. 가\n규칙", key);

        // then
        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(again.headers().firstValue("Idempotent-Replayed")).hasValue("true");
        assertThat(llm.embeddingCalls()).isEqualTo(calls);
    }

    @Test
    void 임베딩이_실패하면_503이고_기존_문서와_조각은_그대로다() throws Exception {
        // given
        put(TEST_DOC, "테스트 정책", "# 테스트 정책\n\n## 1. 가\n원래 규칙\n\n## 2. 나\n규칙", key());
        llm.failEmbeddings();

        // when
        HttpResponse<String> response = put(TEST_DOC, "바뀐 정책", "# 바뀐 정책\n\n## 1. 다\n새 규칙", key());

        // then
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(objectMapper.readTree(response.body()).get("code").asText())
                .isEqualTo("LLM_UNAVAILABLE");
        assertThat(chunksOf(TEST_DOC)).isEqualTo(2);
        assertThat(getJson("/agent/policies/" + TEST_DOC).get("title").asText())
                .isEqualTo("테스트 정책");
    }

    @Test
    void 삭제하면_문서와_조각이_없어지고_다시_삭제해도_204다() throws Exception {
        // given
        put(TEST_DOC, "테스트 정책", "# 테스트 정책\n\n## 1. 가\n규칙", key());

        // when
        HttpResponse<String> first = delete(TEST_DOC);
        HttpResponse<String> again = delete(TEST_DOC);

        // then
        assertThat(first.statusCode()).isEqualTo(204);
        assertThat(again.statusCode()).isEqualTo(204);
        assertThat(chunksOf(TEST_DOC)).isZero();
        HttpResponse<String> missing = get("/agent/policies/" + TEST_DOC);
        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(objectMapper.readTree(missing.body()).get("code").asText())
                .isEqualTo("NOT_FOUND");
    }

    @Test
    void 잘못된_docId나_빈_본문은_400이고_운영자_헤더가_없으면_401이다() throws Exception {
        assertThat(put("Policy_01", "제목", "본문", key()).statusCode()).isEqualTo(400);
        assertThat(put(TEST_DOC, "제목", " ", key()).statusCode()).isEqualTo(400);
        assertThat(put(TEST_DOC, "제목", "본문", null).statusCode()).isEqualTo(400); // 멱등성 키 없음

        HttpResponse<String> anonymous =
                http.send(
                        HttpRequest.newBuilder(uri("/agent/policies/" + TEST_DOC))
                                .header("Content-Type", "application/json")
                                .header("Idempotency-Key", key())
                                .PUT(
                                        HttpRequest.BodyPublishers.ofString(
                                                "{\"title\":\"제목\",\"contentMd\":\"본문\"}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertThat(anonymous.statusCode()).isEqualTo(401);
        assertThat(chunksOf(TEST_DOC)).isZero();
    }

    // ---- 도우미 ----

    private int chunksOf(String docId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM vector_store WHERE metadata::jsonb ->> 'docId' = ?",
                Integer.class,
                docId);
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private HttpResponse<String> put(String docId, String title, String contentMd, String key)
            throws Exception {
        HttpRequest.Builder request =
                HttpRequest.newBuilder(uri("/agent/policies/" + docId))
                        .header("X-Operator-Id", String.valueOf(OPERATOR))
                        .header("Content-Type", "application/json")
                        .PUT(
                                HttpRequest.BodyPublishers.ofString(
                                        objectMapper.writeValueAsString(
                                                Map.of("title", title, "contentMd", contentMd))));
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> delete(String docId) throws Exception {
        return http.send(
                HttpRequest.newBuilder(uri("/agent/policies/" + docId))
                        .header("X-Operator-Id", String.valueOf(OPERATOR))
                        .DELETE()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(
                HttpRequest.newBuilder(uri(path))
                        .header("X-Operator-Id", String.valueOf(OPERATOR))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode getJson(String path) throws Exception {
        HttpResponse<String> response = get(path);
        assertThat(response.statusCode()).isEqualTo(200);
        return objectMapper.readTree(response.body());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
