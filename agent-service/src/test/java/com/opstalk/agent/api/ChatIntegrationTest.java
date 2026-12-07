package com.opstalk.agent.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.agent.FakeClaudeApi;
import com.opstalk.agent.PostgresTestContainer;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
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
 * 채팅 (docs/06 6장, docs/08 8장). 20 완료 기준: 질문 → 토큰 스트리밍 (도구 없이).
 *
 * <p>Claude 대신 {@link FakeClaudeApi} 가 실제 API 형식으로 답합니다. 우리가 보내는 요청 내용도 여기서 확인합니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresTestContainer.class)
@ActiveProfiles("test")
class ChatIntegrationTest {

    static final long OPERATOR = 1L;
    static final long OTHER_OPERATOR = 2L;

    static final FakeClaudeApi claude = new FakeClaudeApi();

    @DynamicPropertySource
    static void claudeUrl(DynamicPropertyRegistry registry) {
        registry.add("spring.ai.anthropic.base-url", claude::baseUrl);
    }

    @AfterAll
    static void stop() {
        claude.stop();
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper objectMapper;

    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void reset() {
        claude.reset();
        jdbc.update("DELETE FROM message");
        jdbc.update("DELETE FROM conversation");
    }

    // ---- 완료 기준 ----

    @Test
    void 질문하면_답변을_토큰으로_스트리밍하고_기록을_저장한다() throws Exception {
        // given
        UUID conversationId = startConversation(OPERATOR);
        claude.willAnswer("A-100 ", "재고는 ", "조회 도구가 ", "아직 없어요.");

        // when
        Sse sse = send(conversationId, OPERATOR, "A-100 몇 개야?", "c-1");

        // then: token 4개 → done
        assertThat(sse.status()).isEqualTo(200);
        assertThat(sse.names()).containsExactly("token", "token", "token", "token", "done");
        assertThat(sse.tokens()).isEqualTo("A-100 재고는 조회 도구가 아직 없어요.");
        long messageId = sse.events().getLast().data().get("messageId").asLong();

        // 기록: 질문·답변, 대화 제목은 첫 질문
        JsonNode history =
                getJson("/agent/conversations/" + conversationId + "/messages", OPERATOR);
        assertThat(history).hasSize(2);
        assertThat(history.get(0).get("role").asText()).isEqualTo("USER");
        assertThat(history.get(0).get("text").asText()).isEqualTo("A-100 몇 개야?");
        assertThat(history.get(1).get("role").asText()).isEqualTo("ASSISTANT");
        assertThat(history.get(1).get("id").asLong()).isEqualTo(messageId);
        assertThat(history.get(1).get("text").asText()).isEqualTo(sse.tokens());
        assertThat(history.get(1).get("action").isNull()).isTrue();
        JsonNode list = getJson("/agent/conversations", OPERATOR);
        assertThat(list.get("content").get(0).get("title").asText()).isEqualTo("A-100 몇 개야?");
    }

    @Test
    void 생각_과정은_화면으로_보내지_않는다() throws Exception {
        // given
        UUID conversationId = startConversation(OPERATOR);
        claude.willAnswer("답변");

        // when
        Sse sse = send(conversationId, OPERATOR, "안녕", "c-1");

        // then: 가짜 서버는 답변 앞에 "SECRET-THINKING" thinking 블록을 보냄
        assertThat(sse.raw()).doesNotContain("SECRET-THINKING").doesNotContain("SIG");
        assertThat(sse.tokens()).isEqualTo("답변");
    }

    // ---- Claude 로 보내는 요청 ----

    @Test
    void Claude_요청에는_temperature가_없고_max_tokens와_시스템_프롬프트가_있다() throws Exception {
        // given
        UUID conversationId = startConversation(OPERATOR);

        // when
        send(conversationId, OPERATOR, "안녕", "c-1");

        // then: temperature 를 보내면 claude-sonnet-5-5 가 400 으로 거절함
        JsonNode request = claude.requests().getFirst();
        assertThat(request.has("temperature")).isFalse();
        assertThat(request.get("max_tokens").asInt()).isEqualTo(16000);
        assertThat(request.get("model").asText()).isEqualTo("claude-sonnet-5-5");
        assertThat(request.get("stream").asBoolean()).isTrue();
        assertThat(request.get("system").toString()).contains("재고·주문 운영 도우미");
        assertThat(request.has("thinking")).isFalse(); // 생략 = 모델 기본(adaptive)
    }

    @Test
    void 두_번째_질문에는_앞의_질문과_답변을_함께_보낸다() throws Exception {
        // given
        UUID conversationId = startConversation(OPERATOR);
        claude.willAnswer("첫 답변");
        send(conversationId, OPERATOR, "첫 질문", "c-1");
        claude.willAnswer("두 번째 답변");

        // when
        send(conversationId, OPERATOR, "두 번째 질문", "c-2");

        // then
        JsonNode messages = claude.requests().get(1).get("messages");
        assertThat(messages).hasSize(3);
        assertThat(roleAndText(messages.get(0))).isEqualTo("user:첫 질문");
        assertThat(roleAndText(messages.get(1))).isEqualTo("assistant:첫 답변");
        assertThat(roleAndText(messages.get(2))).isEqualTo("user:두 번째 질문");
    }

    @Test
    void 기록이_길면_최근_20개만_보낸다() throws Exception {
        // given: 질문·답변 15쌍 (30개)
        UUID conversationId = startConversation(OPERATOR);
        for (int i = 1; i <= 15; i++) {
            insertMessage(conversationId, "USER", "질문" + i);
            insertMessage(conversationId, "ASSISTANT", "답변" + i);
        }

        // when
        send(conversationId, OPERATOR, "새 질문", "c-new");

        // then: 최근 20개(질문6 ~ 답변15) + 새 질문
        JsonNode messages = claude.requests().getFirst().get("messages");
        assertThat(messages).hasSize(21);
        assertThat(roleAndText(messages.get(0))).isEqualTo("user:질문6");
        assertThat(roleAndText(messages.get(19))).isEqualTo("assistant:답변15");
        assertThat(roleAndText(messages.get(20))).isEqualTo("user:새 질문");
    }

    // ---- 실패·중복 ----

    @Test
    void 같은_clientMessageId로_다시_보내면_409이고_Claude를_다시_부르지_않는다() throws Exception {
        // given
        UUID conversationId = startConversation(OPERATOR);
        send(conversationId, OPERATOR, "안녕", "c-1");

        // when
        Sse again = send(conversationId, OPERATOR, "안녕", "c-1");

        // then
        assertThat(again.status()).isEqualTo(409);
        assertThat(again.json().get("code").asText()).isEqualTo("IDEMPOTENCY_IN_PROGRESS");
        assertThat(claude.requests()).hasSize(1);
        assertThat(countMessages(conversationId)).isEqualTo(2);
    }

    @Test
    void Claude_호출이_실패하면_error_이벤트를_보내고_같은_메시지로_다시_보낼_수_있다() throws Exception {
        // given
        UUID conversationId = startConversation(OPERATOR);
        claude.willFail(400);

        // when
        Sse failed = send(conversationId, OPERATOR, "안녕", "c-1");

        // then: 질문은 기록에서 지워져 같은 clientMessageId 로 재시도 가능
        assertThat(failed.names()).containsExactly("error");
        assertThat(failed.events().getFirst().data().get("code").asText())
                .isEqualTo("LLM_UNAVAILABLE");
        assertThat(countMessages(conversationId)).isZero();

        claude.willAnswer("이번엔 성공");
        Sse retried = send(conversationId, OPERATOR, "안녕", "c-1");
        assertThat(retried.names()).endsWith("done");
        assertThat(countMessages(conversationId)).isEqualTo(2);
    }

    @Test
    void 안전상_거절되면_error_이벤트로_알린다() throws Exception {
        // given
        UUID conversationId = startConversation(OPERATOR);
        claude.willRefuse();

        // when
        Sse sse = send(conversationId, OPERATOR, "안녕", "c-1");

        // then
        assertThat(sse.names()).containsExactly("error");
        assertThat(sse.events().getFirst().data().get("message").asText()).contains("답할 수 없습니다");
        assertThat(countMessages(conversationId)).isZero();
    }

    // ---- 대화 소유·입력 검증 ----

    @Test
    void 다른_운영자의_대화는_404이고_목록에도_없다() throws Exception {
        // given
        UUID conversationId = startConversation(OPERATOR);

        // when & then
        Sse sse = send(conversationId, OTHER_OPERATOR, "안녕", "c-1");
        assertThat(sse.status()).isEqualTo(404);
        assertThat(sse.json().get("code").asText()).isEqualTo("CONVERSATION_NOT_FOUND");
        assertThat(
                        get("/agent/conversations/" + conversationId + "/messages", OTHER_OPERATOR)
                                .statusCode())
                .isEqualTo(404);
        assertThat(getJson("/agent/conversations", OTHER_OPERATOR).get("totalElements").asInt())
                .isZero();
        assertThat(claude.requests()).isEmpty();
    }

    @Test
    void 빈_질문은_400_VALIDATION_FAILED() throws Exception {
        // given
        UUID conversationId = startConversation(OPERATOR);

        // when
        Sse sse = send(conversationId, OPERATOR, " ", "c-1");

        // then
        assertThat(sse.status()).isEqualTo(400);
        assertThat(sse.json().get("code").asText()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void 운영자_헤더가_없으면_401() throws Exception {
        // when
        HttpResponse<String> response =
                http.send(
                        HttpRequest.newBuilder(uri("/agent/conversations"))
                                .POST(HttpRequest.BodyPublishers.noBody())
                                .build(),
                        HttpResponse.BodyHandlers.ofString());

        // then
        assertThat(response.statusCode()).isEqualTo(401);
    }

    // ---- 도우미 ----

    record Event(String name, JsonNode data) {}

    record Sse(int status, String raw, List<Event> events, JsonNode json) {
        List<String> names() {
            return events.stream().map(Event::name).toList();
        }

        String tokens() {
            StringBuilder text = new StringBuilder();
            events.stream()
                    .filter(e -> e.name().equals("token"))
                    .forEach(e -> text.append(e.data().get("text").asText()));
            return text.toString();
        }
    }

    private UUID startConversation(long operatorId) throws Exception {
        HttpResponse<String> response =
                http.send(
                        HttpRequest.newBuilder(uri("/agent/conversations"))
                                .header("X-Operator-Id", String.valueOf(operatorId))
                                .POST(HttpRequest.BodyPublishers.noBody())
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(201);
        return UUID.fromString(
                objectMapper.readTree(response.body()).get("conversationId").asText());
    }

    /** 화면처럼 SSE 로 질문을 보내고 스트림이 닫힐 때까지 읽습니다. */
    private Sse send(UUID conversationId, long operatorId, String text, String clientMessageId)
            throws Exception {
        String body =
                objectMapper.writeValueAsString(
                        Map.of("text", text, "clientMessageId", clientMessageId));
        HttpResponse<String> response =
                http.send(
                        HttpRequest.newBuilder(
                                        uri("/agent/conversations/" + conversationId + "/messages"))
                                .timeout(Duration.ofSeconds(30))
                                .header("X-Operator-Id", String.valueOf(operatorId))
                                .header("Content-Type", "application/json")
                                .header("Accept", "text/event-stream")
                                .POST(HttpRequest.BodyPublishers.ofString(body))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        String raw = response.body();
        if (response.statusCode() != 200) {
            return new Sse(response.statusCode(), raw, List.of(), objectMapper.readTree(raw));
        }
        return new Sse(200, raw, parse(raw), null);
    }

    private List<Event> parse(String raw) throws IOException {
        List<Event> events = new ArrayList<>();
        for (String block : raw.split("\n\n")) {
            String name = null;
            StringBuilder data = new StringBuilder();
            for (String line : block.split("\n")) {
                if (line.startsWith("event:")) {
                    name = line.substring(6).trim();
                } else if (line.startsWith("data:")) {
                    data.append(line.substring(5));
                }
            }
            if (name != null) {
                events.add(new Event(name, objectMapper.readTree(data.toString())));
            }
        }
        return events;
    }

    private HttpResponse<String> get(String path, long operatorId) throws Exception {
        return http.send(
                HttpRequest.newBuilder(uri(path))
                        .header("X-Operator-Id", String.valueOf(operatorId))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode getJson(String path, long operatorId) throws Exception {
        HttpResponse<String> response = get(path, operatorId);
        assertThat(response.statusCode()).isEqualTo(200);
        return objectMapper.readTree(response.body());
    }

    private void insertMessage(UUID conversationId, String role, String text) {
        jdbc.update(
                "INSERT INTO message (conversation_id, role, content) VALUES (?, ?, ?::jsonb)",
                conversationId,
                role,
                "{\"text\":\"" + text + "\"}");
    }

    private int countMessages(UUID conversationId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM message WHERE conversation_id = ?",
                Integer.class,
                conversationId);
    }

    private static String roleAndText(JsonNode message) {
        JsonNode content = message.get("content");
        String text = content.isTextual() ? content.asText() : content.get(0).get("text").asText();
        return message.get("role").asText() + ":" + text;
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
