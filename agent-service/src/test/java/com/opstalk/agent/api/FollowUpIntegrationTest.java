package com.opstalk.agent.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.agent.FakeOpenAiApi;
import com.opstalk.agent.FakeServiceApi;
import com.opstalk.agent.PostgresTestContainer;
import com.opstalk.agent.action.ActionType;
import com.opstalk.agent.action.Basis;
import com.opstalk.agent.action.ItemParams;
import com.opstalk.agent.action.PendingAction;
import com.opstalk.agent.action.PendingAction.Line;
import com.opstalk.agent.action.PendingActionRepository;
import com.opstalk.agent.rag.PolicyIngestor;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 후속 제안 (26, docs/08 7.3): 입고 확인 → 같은 품목의 보류 주문을 정책 순서·가용 재고 안에서 골라 재처리 카드를 확인 응답 {@code followUp}
 * 으로.
 *
 * <p>readModel 은 테이블에 직접 넣고, 재고·주문 서비스는 {@link FakeServiceApi}, LLM·임베딩은 {@link FakeOpenAiApi}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresTestContainer.class)
@ActiveProfiles("test")
class FollowUpIntegrationTest {

    static final long OPERATOR = 1L;
    static final UUID CONVERSATION = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
    static final Instant T0 = Instant.parse("2026-12-10T01:00:00Z");
    static final String POLICY_DOC = "test-follow-up-policy";
    static final String POLICY_TITLE = "재고 부족 처리 기준";
    static final String POLICY_SECTION = "3. 재처리 우선순위";

    static final FakeOpenAiApi llm = new FakeOpenAiApi();
    static final FakeServiceApi stockService = new FakeServiceApi();
    static final FakeServiceApi orderService = new FakeServiceApi();

    @DynamicPropertySource
    static void urls(DynamicPropertyRegistry registry) {
        registry.add("spring.ai.openai.base-url", llm::baseUrl);
        registry.add("services.stock-url", stockService::baseUrl);
        registry.add("services.order-url", orderService::baseUrl);
    }

    @AfterAll
    static void stop() {
        llm.stop();
        stockService.stop();
        orderService.stop();
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper objectMapper;
    @Autowired PendingActionRepository actions;
    @Autowired VectorStore vectorStore;

    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void reset() {
        llm.reset();
        stockService.reset();
        orderService.reset();
        cleanUp();
        jdbc.update(
                "INSERT INTO conversation (conversation_id, operator_id, title) VALUES (?, ?, ?)",
                CONVERSATION,
                OPERATOR,
                "B-200 30개 들어왔어");
        // 정책 근거: 가짜 임베딩은 글자 겹침으로 비교하므로 검색 질문과 같은 말을 넣음
        vectorStore.add(
                List.of(
                        new Document(
                                "재고 부족 주문 재처리 우선순위: 우선 거래처(PRIORITY) 주문을 먼저, 같은 등급이면 먼저 접수된 주문부터."
                                        + " 가용재고로 전체를 채울 수 없는 주문은 건너뛴다.",
                                Map.of(
                                        PolicyIngestor.DOC_ID, POLICY_DOC,
                                        PolicyIngestor.TITLE, POLICY_TITLE,
                                        PolicyIngestor.SECTION, POLICY_SECTION))));
    }

    /** 다른 테스트 클래스에 데이터가 남지 않게 */
    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM pending_action_item");
        jdbc.update("DELETE FROM pending_action");
        jdbc.update("DELETE FROM idempotency_record");
        jdbc.update("DELETE FROM message");
        jdbc.update("DELETE FROM conversation");
        jdbc.update("DELETE FROM readmodel.order_status");
        jdbc.update("DELETE FROM vector_store WHERE metadata::jsonb ->> 'docId' = ?", POLICY_DOC);
    }

    @Test
    void 입고를_확인하면_정책_순서대로_가용_재고_안의_보류_주문으로_재처리_카드를_붙인다() throws Exception {
        // 정책 순서: 우선 거래처 2002(30) → 접수 순 2001(20) → 2003(40, 남은 10 으로 부족해 건너뜀) → 2004(5)
        shortOrder(2001, "△△유통", "NORMAL", 20, 1);
        shortOrder(2002, "OO상사", "PRIORITY", 30, 5);
        shortOrder(2003, "□□마트", "NORMAL", 40, 2);
        shortOrder(2004, "◇◇물산", "NORMAL", 5, 3);
        shortOrder(2100, "다른품목", "PRIORITY", 1, 0, "A-100"); // 다른 품목은 대상 아님
        receiptOk(30, 60);
        currentOrders(List.of(2002L, 2001L, 2004L));
        llm.willAnswer("입고로 보류 주문 3건을 처리할 수 있습니다. ", "재처리할까요?");

        UUID receive = receiveAction(30);
        HttpResponse<String> res = confirm(receive, "confirm:" + receive);

        assertThat(res.statusCode()).isEqualTo(200);
        JsonNode body = json(res);
        assertThat(body.get("status").asText()).isEqualTo("DONE");
        JsonNode followUp = body.get("followUp");
        assertThat(followUp.get("message").asText()).isEqualTo("입고로 보류 주문 3건을 처리할 수 있습니다. 재처리할까요?");
        JsonNode card = followUp.get("action");
        assertThat(card.get("actionType").asText()).isEqualTo("RETRY");
        assertThat(card.get("status").asText()).isEqualTo("PROPOSED");
        assertThat(displayTexts(card))
                .containsExactly(
                        "OO상사 · 주문 2002 · B-200 30개",
                        "△△유통 · 주문 2001 · B-200 20개",
                        "◇◇물산 · 주문 2004 · B-200 5개");
        assertThat(card.get("basis").get(0).get("source").asText()).isEqualTo(POLICY_TITLE);
        assertThat(card.get("basis").get(0).get("section").asText()).isEqualTo(POLICY_SECTION);

        // 카드는 같은 대화·운영자의 PROPOSED 작업으로 저장 (그대로 확인할 수 있음)
        UUID followUpId = UUID.fromString(card.get("actionId").asText());
        PendingAction saved = actions.findById(followUpId).orElseThrow();
        assertThat(saved.getConversationId()).isEqualTo(CONVERSATION);
        assertThat(saved.getOperatorId()).isEqualTo(OPERATOR);

        // LLM 에는 고른 주문·건너뛴 주문·정책 근거를 사실로 넘김 (도구 없이 문장만)
        JsonNode request = llm.requests().get(0);
        String facts = request.get("messages").get(1).get("content").asText();
        assertThat(facts).contains("B-200 30개", "주문 2002", "주문 2003", "가용 재고 부족", "재처리 우선순위");
        assertThat(request.has("tools")).isFalse();

        // 대화: SYSTEM_EVENT(화면엔 안 보임) + 카드 단 안내. 새로고침하면 안내와 카드가 보임
        assertThat(
                        jdbc.queryForList(
                                "SELECT role FROM message WHERE conversation_id = ? ORDER BY id",
                                String.class,
                                CONVERSATION))
                .containsExactly("SYSTEM_EVENT", "ASSISTANT");
        JsonNode history = json(history());
        assertThat(history).hasSize(1);
        assertThat(history.get(0).get("text").asText()).isEqualTo(followUp.get("message").asText());
        assertThat(history.get(0).get("action").get("actionId").asText())
                .isEqualTo(followUpId.toString());
        // 대화 제목은 그대로
        assertThat(
                        jdbc.queryForObject(
                                "SELECT title FROM conversation WHERE conversation_id = ?",
                                String.class,
                                CONVERSATION))
                .isEqualTo("B-200 30개 들어왔어");
    }

    @Test
    void LLM_이_실패해도_정해_둔_문장으로_카드를_붙인다() throws Exception {
        shortOrder(2001, "△△유통", "NORMAL", 20, 1);
        shortOrder(2003, "□□마트", "NORMAL", 40, 2);
        receiptOk(30, 30);
        currentOrders(List.of(2001L));
        llm.willFail(500);

        UUID receive = receiveAction(30);
        JsonNode body = json(confirm(receive, "confirm:" + receive));

        assertThat(body.get("status").asText()).isEqualTo("DONE");
        assertThat(body.get("followUp").get("message").asText())
                .isEqualTo("입고로 보류 주문 1건을 처리할 수 있습니다. 가용 재고가 모자란 1건은 이번에 넣지 않았습니다. 재처리할까요?");
        assertThat(displayTexts(body.get("followUp").get("action")))
                .containsExactly("△△유통 · 주문 2001 · B-200 20개");
    }

    @Test
    void 보류_주문이_없거나_가용_재고로_채울_수_없으면_후속_제안이_없다() throws Exception {
        receiptOk(30, 30);
        UUID none = receiveAction(30);
        JsonNode body = json(confirm(none, "confirm:" + none));
        assertThat(body.get("status").asText()).isEqualTo("DONE");
        assertThat(body.has("followUp")).isFalse();
        // 보류 주문이 없으면 재고·LLM 을 부르지 않음
        assertThat(stockService.requests("GET", "/stocks/B-200")).isEmpty();

        shortOrder(2003, "□□마트", "NORMAL", 40, 2);
        UUID tooSmall = receiveAction(30);
        body = json(confirm(tooSmall, "confirm:" + tooSmall));
        assertThat(body.has("followUp")).isFalse();

        assertThat(llm.requests()).isEmpty();
        assertThat(count("RETRY")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM message", Integer.class)).isZero();
    }

    @Test
    void 입고가_아닌_작업에는_후속_제안이_없다() throws Exception {
        shortOrder(2001, "△△유통", "NORMAL", 20, 1);
        orderService.willReturn(
                "POST",
                "/orders/2001/retry",
                202,
                "{\"orderId\":2001,\"status\":\"PENDING\",\"retryCount\":1}");
        UUID retry = save(ActionType.RETRY, List.of(line(ItemParams.forOrder(2001, null))));

        JsonNode body = json(confirm(retry, "confirm:" + retry));

        assertThat(body.get("status").asText()).isEqualTo("DONE");
        assertThat(body.has("followUp")).isFalse();
        assertThat(llm.requests()).isEmpty();
    }

    @Test
    void 후속_제안이_실패해도_확인은_성공하고_같은_키로_다시_보내도_같은_응답() throws Exception {
        shortOrder(2001, "△△유통", "NORMAL", 20, 1);
        receiptOk(30, 30);
        // 카드를 만들 때 주문 서비스 조회가 실패
        orderService.willReturn("/orders?ids=2001&size=1", 500, "{\"code\":\"INTERNAL_ERROR\"}");

        UUID receive = receiveAction(30);
        HttpResponse<String> first = confirm(receive, "confirm:" + receive);

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(json(first).get("status").asText()).isEqualTo("DONE");
        assertThat(json(first).has("followUp")).isFalse();
        assertThat(status(receive)).isEqualTo("DONE");

        // 멱등성 기록도 커밋됨 (후속 제안의 실패가 확인 트랜잭션을 롤백시키지 않음) → 같은 키는 replay
        HttpResponse<String> again = confirm(receive, "confirm:" + receive);
        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(again.headers().firstValue("Idempotent-Replayed")).contains("true");
        assertThat(stockService.requests("POST", "/stocks/B-200/receipts")).hasSize(1);
    }

    @Test
    void 보류_주문_조회_SQL_이_실패해도_확인은_성공하고_기록된다() throws Exception {
        receiptOk(30, 30);
        UUID receive = receiveAction(30);
        jdbc.execute("ALTER TABLE readmodel.order_status RENAME TO order_status_gone");
        try {
            HttpResponse<String> res = confirm(receive, "confirm:" + receive);

            assertThat(res.statusCode()).isEqualTo(200);
            assertThat(json(res).get("status").asText()).isEqualTo("DONE");
            assertThat(json(res).has("followUp")).isFalse();
            // 멱등성 기록까지 커밋됨
            HttpResponse<String> again = confirm(receive, "confirm:" + receive);
            assertThat(again.headers().firstValue("Idempotent-Replayed")).contains("true");
        } finally {
            jdbc.execute("ALTER TABLE readmodel.order_status_gone RENAME TO order_status");
        }
    }

    @Test
    void 같은_키로_다시_보내면_후속_카드를_다시_만들지_않고_처음_응답을_돌려준다() throws Exception {
        shortOrder(2001, "△△유통", "NORMAL", 20, 1);
        receiptOk(30, 30);
        currentOrders(List.of(2001L));
        llm.willAnswer("재처리할까요?");

        UUID receive = receiveAction(30);
        JsonNode first = json(confirm(receive, "confirm:" + receive));
        JsonNode again = json(confirm(receive, "confirm:" + receive));

        assertThat(again.get("followUp").get("action").get("actionId").asText())
                .isEqualTo(first.get("followUp").get("action").get("actionId").asText());
        assertThat(count("RETRY")).isEqualTo(1);
        assertThat(llm.requests()).hasSize(1);
    }

    // ---- 준비 ----

    UUID receiveAction(int qty) {
        return save(ActionType.RECEIVE, List.of(line(ItemParams.receive("B-200", qty, null))));
    }

    UUID save(ActionType type, List<Line> lines) {
        return actions.save(
                        PendingAction.propose(
                                CONVERSATION,
                                OPERATOR,
                                type,
                                "테스트 카드",
                                lines,
                                List.<Basis>of(),
                                Instant.now(),
                                Duration.ofMinutes(5)))
                .getActionId();
    }

    static Line line(ItemParams params) {
        return new Line(params, "항목", null);
    }

    void shortOrder(long orderId, String customer, String grade, int qty, int minutesAfterT0) {
        shortOrder(orderId, customer, grade, qty, minutesAfterT0, "B-200");
    }

    void shortOrder(
            long orderId, String customer, String grade, int qty, int minutesAfterT0, String sku) {
        Timestamp at = Timestamp.from(T0.plusSeconds(60L * minutesAfterT0));
        jdbc.update(
                "INSERT INTO readmodel.order_status (order_id, customer_id, customer_name,"
                        + " customer_grade, sku, product_name, quantity, status, short_reason,"
                        + " created_at, updated_at) VALUES (?, 1, ?, ?, ?, '라벨 프린터', ?,"
                        + " 'STOCK_SHORT', 'INSUFFICIENT', ?, ?)",
                orderId,
                customer,
                grade,
                sku,
                qty,
                at,
                at);
    }

    /** 입고 성공 + 그 뒤 재고 서비스의 가용 재고 */
    void receiptOk(int qty, int availableAfter) {
        stockService.willReturn(
                "POST",
                "/stocks/B-200/receipts",
                201,
                "{\"receiptId\":7,\"sku\":\"B-200\",\"quantity\":%d,\"snapshot\":{\"onHand\":%d,\"reserved\":0,\"available\":%d}}"
                        .formatted(qty, availableAfter, availableAfter));
        stockService.willReturn(
                "/stocks/B-200",
                200,
                "{\"sku\":\"B-200\",\"productName\":\"라벨 프린터\",\"onHand\":%d,\"reserved\":0,\"available\":%d,\"updatedAt\":\"2026-12-10T01:00:00Z\"}"
                        .formatted(availableAfter, availableAfter));
    }

    /** 주문 서비스의 지금 상태 (카드를 만들 때 다시 확인). readModel 과 같은 순서·값 */
    void currentOrders(List<Long> ids) {
        Map<Long, String> rows = new java.util.HashMap<>();
        jdbc.query(
                "SELECT order_id, customer_name, quantity FROM readmodel.order_status",
                rs -> {
                    rows.put(
                            rs.getLong("order_id"),
                            """
                            {"orderId":%d,"customerId":1,"customerName":"%s","sku":"B-200","productName":"라벨 프린터",
                             "quantity":%d,"status":"STOCK_SHORT","shortReason":"INSUFFICIENT","retryCount":0,
                             "channel":"MANUAL","createdBy":1,"createdAt":"2026-12-10T01:00:00Z","updatedAt":"2026-12-10T01:00:00Z"}\
                            """
                                    .formatted(
                                            rs.getLong("order_id"),
                                            rs.getString("customer_name"),
                                            rs.getInt("quantity")));
                });
        List<String> content = new ArrayList<>();
        ids.forEach(id -> content.add(rows.get(id)));
        String query =
                "/orders?ids="
                        + String.join(",", ids.stream().map(String::valueOf).toList())
                        + "&size="
                        + ids.size();
        orderService.willReturn(
                query,
                200,
                "{\"content\":[%s],\"page\":0,\"size\":%d,\"totalElements\":%d}"
                        .formatted(String.join(",", content), ids.size(), ids.size()));
    }

    int count(String type) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM pending_action WHERE action_type = ?", Integer.class, type);
    }

    String status(UUID id) {
        return jdbc.queryForObject(
                "SELECT status FROM pending_action WHERE action_id = ?", String.class, id);
    }

    static List<String> displayTexts(JsonNode card) {
        List<String> out = new ArrayList<>();
        card.get("items").forEach(i -> out.add(i.get("displayText").asText()));
        return out;
    }

    // ---- HTTP ----

    HttpResponse<String> confirm(UUID id, String key) throws Exception {
        return send(
                HttpRequest.newBuilder(
                                URI.create(
                                        "http://localhost:"
                                                + port
                                                + "/agent/actions/"
                                                + id
                                                + "/confirm"))
                        .header("X-Operator-Id", String.valueOf(OPERATOR))
                        .header("Idempotency-Key", key)
                        .POST(HttpRequest.BodyPublishers.noBody()));
    }

    HttpResponse<String> history() throws Exception {
        return send(
                HttpRequest.newBuilder(
                                URI.create(
                                        "http://localhost:"
                                                + port
                                                + "/agent/conversations/"
                                                + CONVERSATION
                                                + "/messages"))
                        .header("X-Operator-Id", String.valueOf(OPERATOR))
                        .GET());
    }

    HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return http.send(
                request.timeout(Duration.ofSeconds(30)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    JsonNode json(HttpResponse<String> res) throws Exception {
        return objectMapper.readTree(res.body());
    }
}
