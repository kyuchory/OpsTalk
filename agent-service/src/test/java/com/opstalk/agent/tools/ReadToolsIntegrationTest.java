package com.opstalk.agent.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.agent.FakeOpenAiApi;
import com.opstalk.agent.FakeServiceApi;
import com.opstalk.agent.PostgresTestContainer;
import com.opstalk.agent.chat.FakeChatStreamSink;
import com.opstalk.agent.client.CustomerView;
import com.opstalk.agent.client.OrderView;
import com.opstalk.agent.readmodel.StockRow;
import com.opstalk.agent.readmodel.StockShortOrderRow;
import com.opstalk.agent.readmodel.StockShortSummaryRow;
import com.opstalk.common.event.type.CustomerGrade;
import com.opstalk.common.event.type.OrderStatus;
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
import org.assertj.core.api.InstanceOfAssertFactories;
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
 * 조회 도구 (docs/08 6장) 와 readModel 조회 API (docs/06 6장). 21 완료 기준: "A-100 몇 개야?" → get_stock → 답변.
 *
 * <p>OpenAI 는 {@link FakeOpenAiApi}, 주문·재고 서비스는 {@link FakeServiceApi}, readModel 은 테스트 DB 의
 * readmodel 스키마.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresTestContainer.class)
@ActiveProfiles("test")
class ReadToolsIntegrationTest {

    static final long OPERATOR = 1L;
    static final Instant T0 = Instant.parse("2026-12-03T05:00:00Z");

    static final FakeOpenAiApi llm = new FakeOpenAiApi();
    static final FakeServiceApi stockService = new FakeServiceApi();
    static final FakeServiceApi orderService = new FakeServiceApi();

    static final String A100 =
            """
            {"sku":"A-100","productName":"무선 바코드 스캐너","onHand":70,"reserved":20,"available":50,
             "updatedAt":"2026-12-03T05:00:00Z"}\
            """;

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
    @Autowired StockTools stockTools;
    @Autowired OrderTools orderTools;

    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    final FakeChatStreamSink sink = new FakeChatStreamSink();

    @BeforeEach
    void reset() {
        llm.reset();
        stockService.reset();
        orderService.reset();
        jdbc.update("DELETE FROM message");
        jdbc.update("DELETE FROM conversation");
        jdbc.update("DELETE FROM readmodel.order_status");
        jdbc.update("DELETE FROM readmodel.stock_snapshot");
    }

    // ---- 완료 기준: 채팅에서 도구 호출 ----

    @Test
    void 재고를_물으면_get_stock으로_원본을_조회해_답하고_화면에_진행을_알린다() throws Exception {
        // given: A-100 을 기다리는 보류 주문 2건 (다른 품목·다른 상태는 세지 않음)
        stockService.willReturn("/stocks/A-100", 200, A100);
        order(1001, "OO상사", "PRIORITY", "A-100", 30, "STOCK_SHORT", 1);
        order(1002, "△△유통", "NORMAL", "A-100", 40, "STOCK_SHORT", 2);
        order(1003, "OO상사", "PRIORITY", "B-200", 5, "STOCK_SHORT", 3);
        order(1004, "OO상사", "PRIORITY", "A-100", 9, "CONFIRMED", 4);
        llm.willCallTool("get_stock", "{\"sku\":\"A-100\"}");
        llm.willAnswer("A-100 은 ", "가용 50개예요.");
        UUID conversationId = startConversation();

        // when
        List<Event> events = send(conversationId, "A-100 몇 개야?", "c-1");

        // then: tool start → tool end → 답변 토큰 → done
        assertThat(events)
                .extracting(Event::name)
                .containsExactly("tool", "tool", "token", "token", "done");
        assertThat(events.get(0).data().get("name").asText()).isEqualTo("get_stock");
        assertThat(events.get(0).data().get("phase").asText()).isEqualTo("start");
        assertThat(events.get(0).data().get("label").asText()).isEqualTo("재고 조회 중");
        assertThat(events.get(1).data().get("phase").asText()).isEqualTo("end");

        // then: 도구 결과를 담아 LLM 을 한 번 더 부름
        assertThat(llm.requests()).hasSize(2);
        JsonNode toolMessage = last(llm.requests().get(1).get("messages"));
        assertThat(toolMessage.get("role").asText()).isEqualTo("tool");
        assertThat(toolMessage.get("tool_call_id").asText()).isEqualTo("call_get_stock");
        JsonNode result = objectMapper.readTree(toolMessage.get("content").asText());
        assertThat(result.get("available").asInt()).isEqualTo(50);
        assertThat(result.get("onHand").asInt()).isEqualTo(70);
        assertThat(result.get("stockShortOrders").asLong()).isEqualTo(2);
        assertThat(result.get("stockShortQuantity").asLong()).isEqualTo(70);

        // then: 재고 서비스 호출에 traceId 가 이어지고, 답변은 기록에 저장
        assertThat(stockService.requests()).hasSize(1);
        assertThat(stockService.requests().get(0).traceId()).isNotBlank();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT content->>'text' FROM message WHERE conversation_id = ?"
                                        + " AND role = 'ASSISTANT'",
                                String.class,
                                conversationId))
                .isEqualTo("A-100 은 가용 50개예요.");
    }

    @Test
    void 도구_앞에서_한_말과_도구_뒤_답변은_줄을_나눠_저장한다() throws Exception {
        // given: 모델이 도구 전에 한마디 하고 도구를 부름
        stockService.willReturn("/stocks/A-100", 200, A100);
        llm.willSayThenCallTool("확인해 볼게요.", "get_stock", "{\"sku\":\"A-100\"}");
        llm.willAnswer("가용 50개예요.");
        UUID conversationId = startConversation();

        // when
        List<Event> events = send(conversationId, "A-100 몇 개야?", "c-1");

        // then: 화면에 가는 토큰과 저장된 답변 모두 문단이 나뉨
        assertThat(events)
                .extracting(Event::name)
                .containsExactly("token", "tool", "tool", "token", "done");
        assertThat(events.get(3).data().get("text").asText()).isEqualTo("\n\n가용 50개예요.");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT content->>'text' FROM message WHERE conversation_id = ?"
                                        + " AND role = 'ASSISTANT'",
                                String.class,
                                conversationId))
                .isEqualTo("확인해 볼게요.\n\n가용 50개예요.");
    }

    @Test
    void 채팅_요청에_조회_도구_8개와_정책_검색_도구와_제안_도구_5개를_등록한다() throws Exception {
        // given
        llm.willAnswer("안녕하세요");

        // when
        send(startConversation(), "안녕", "c-1");

        // then
        List<String> names = new ArrayList<>();
        llm.requests()
                .get(0)
                .get("tools")
                .forEach(t -> names.add(t.get("function").get("name").asText()));
        assertThat(names)
                .containsExactlyInAnyOrder(
                        "get_stock",
                        "list_stock",
                        "search_products",
                        "find_customer",
                        "get_order",
                        "search_orders",
                        "find_stock_short_orders",
                        "summarize_stock_short",
                        "search_policy",
                        "propose_order",
                        "propose_receive",
                        "propose_retry",
                        "propose_ship",
                        "propose_cancel");
    }

    @Test
    void 없는_품목이면_도구가_found_false를_돌려주고_대화는_이어진다() throws Exception {
        // given: 재고 서비스가 404
        llm.willCallTool("get_stock", "{\"sku\":\"A-999\"}");
        llm.willAnswer("A-999 는 없는 품목이에요.");

        // when
        List<Event> events = send(startConversation(), "A-999 몇 개야?", "c-1");

        // then
        assertThat(events.getLast().name()).isEqualTo("done");
        JsonNode result = toolResult(llm.requests().get(1));
        assertThat(result.get("found").asBoolean()).isFalse();
        assertThat(result.get("message").asText()).contains("A-999");
    }

    @Test
    void 재고_서비스가_실패해도_도구가_실패를_값으로_돌려주고_대화는_이어진다() throws Exception {
        // given
        stockService.willReturn("/stocks/A-100", 503, "{\"code\":\"SERVICE_UNAVAILABLE\"}");
        llm.willCallTool("get_stock", "{\"sku\":\"A-100\"}");
        llm.willAnswer("지금은 재고를 확인할 수 없어요.");

        // when
        List<Event> events = send(startConversation(), "A-100 몇 개야?", "c-1");

        // then: error 이벤트가 아니라 정상 답변
        assertThat(events).extracting(Event::name).doesNotContain("error").endsWith("done");
        assertThat(toolResult(llm.requests().get(1)).get("error").asText()).contains("조회하지 못했습니다");
    }

    // ---- 도구 단위 (원본 조회) ----

    @Test
    void search_products는_결과가_없으면_없다고_알려준다() {
        // given
        stockService.willReturn(
                "/products?q=스캐너", 200, "[{\"sku\":\"A-100\",\"name\":\"무선 바코드 스캐너\"}]");
        stockService.willReturn("/products?q=없는품목", 200, "[]");

        // when
        Object found = stockTools.searchProducts(" 스캐너 ", sink.toolContext());
        Object none = stockTools.searchProducts("없는품목", sink.toolContext());

        // then
        assertThat(found).asInstanceOf(InstanceOfAssertFactories.LIST).hasSize(1);
        assertThat(none).isInstanceOf(ToolResults.NotFound.class);
        assertThat(sink.toolsStarted).containsExactly("search_products", "search_products");
        assertThat(sink.toolsEnded).containsExactly("search_products", "search_products");
    }

    @Test
    void find_customer는_거래처_후보를_등급과_함께_준다() {
        // given
        orderService.willReturn(
                "/customers?name=상사",
                200,
                """
                [{"customerId":1,"name":"OO상사","grade":"PRIORITY"},
                 {"customerId":3,"name":"□□상사","grade":"NORMAL"}]\
                """);

        // when
        Object result = orderTools.findCustomer("상사", sink.toolContext());

        // then
        assertThat(result)
                .asInstanceOf(InstanceOfAssertFactories.LIST)
                .containsExactly(
                        new CustomerView(1, "OO상사", CustomerGrade.PRIORITY),
                        new CustomerView(3, "□□상사", CustomerGrade.NORMAL));
    }

    @Test
    void get_order는_원본을_주고_없으면_없다고_알려준다() {
        // given
        orderService.willReturn(
                "/orders/1023",
                200,
                """
                {"orderId":1023,"customerId":1,"customerName":"OO상사","sku":"A-100",
                 "productName":"무선 바코드 스캐너","quantity":30,"status":"STOCK_SHORT",
                 "shortReason":"INSUFFICIENT","retryCount":0,"channel":"MANUAL","createdBy":1,
                 "createdAt":"2026-12-03T05:00:00Z","updatedAt":"2026-12-03T05:00:01Z"}\
                """);

        // when
        Object found = orderTools.getOrder(1023L, sink.toolContext());
        Object missing = orderTools.getOrder(9999L, sink.toolContext());

        // then
        assertThat(found).isInstanceOf(OrderView.class);
        assertThat(((OrderView) found).status()).isEqualTo(OrderStatus.STOCK_SHORT);
        assertThat(missing).isInstanceOf(ToolResults.NotFound.class);
        assertThat(orderService.requests()).allMatch(r -> "test-trace".equals(r.traceId()));
    }

    // ---- 도구 단위 (readModel) ----

    @Test
    void find_stock_short_orders는_우선_거래처를_먼저_그다음_접수순으로_가용재고와_함께_준다() {
        // given
        stock("A-100", 70, 60);
        order(1001, "△△유통", "NORMAL", "A-100", 20, "STOCK_SHORT", 1);
        order(1002, "OO상사", "PRIORITY", "A-100", 30, "STOCK_SHORT", 2);
        order(1003, "□□상사", "NORMAL", "A-100", 10, "STOCK_SHORT", 3);
        order(1004, "OO상사", "PRIORITY", "B-200", 5, "STOCK_SHORT", 4); // 재고 현황 없는 품목
        order(1005, "OO상사", "PRIORITY", "A-100", 5, "CONFIRMED", 5); // 보류 아님

        // when
        @SuppressWarnings("unchecked")
        List<StockShortOrderRow> all =
                (List<StockShortOrderRow>)
                        orderTools.findStockShortOrders(null, sink.toolContext());
        @SuppressWarnings("unchecked")
        List<StockShortOrderRow> a100 =
                (List<StockShortOrderRow>)
                        orderTools.findStockShortOrders("A-100", sink.toolContext());

        // then
        assertThat(all)
                .extracting(StockShortOrderRow::orderId)
                .containsExactly(1002L, 1004L, 1001L, 1003L);
        assertThat(a100)
                .extracting(StockShortOrderRow::orderId)
                .containsExactly(1002L, 1001L, 1003L);
        assertThat(a100.getFirst().available()).isEqualTo(10);
        assertThat(all.get(1).available()).isNull();
    }

    @Test
    void 품목_칸에_코드_대신_이름을_넣어도_보류_주문과_주문_목록을_찾는다() {
        // given: 모델이 앞 대화의 품목 이름을 코드 칸에 넣는 경우 (docs/ai-eval.md 5.5)
        stock("A-100", 70, 60);
        order(1001, "△△유통", "NORMAL", "A-100", 20, "STOCK_SHORT", 1);
        order(1002, "OO상사", "PRIORITY", "A-100", 30, "STOCK_SHORT", 2);
        order(1003, "OO상사", "PRIORITY", "B-200", 5, "STOCK_SHORT", 3);

        // when: 이름 전체, 이름 일부
        @SuppressWarnings("unchecked")
        List<StockShortOrderRow> byName =
                (List<StockShortOrderRow>)
                        orderTools.findStockShortOrders("A-100 품목", sink.toolContext());
        OrderTools.OrderSearchResult byPart =
                (OrderTools.OrderSearchResult)
                        orderTools.searchOrders(
                                "STOCK_SHORT", "A-100 품", null, null, sink.toolContext());

        // then
        assertThat(byName).extracting(StockShortOrderRow::orderId).containsExactly(1002L, 1001L);
        assertThat(byPart.totalCount()).isEqualTo(2);
    }

    @Test
    void summarize_stock_short는_품목별_보류_건수와_수량을_보류_수량이_많은_순으로_준다() {
        // given
        stock("A-100", 70, 60);
        order(1001, "△△유통", "NORMAL", "A-100", 20, "STOCK_SHORT", 1);
        order(1002, "OO상사", "PRIORITY", "A-100", 30, "STOCK_SHORT", 2);
        order(1003, "OO상사", "PRIORITY", "B-200", 70, "STOCK_SHORT", 3);
        order(1004, "OO상사", "PRIORITY", "A-100", 99, "SHIPPED", 4);

        // when
        Object result = orderTools.summarizeStockShort(sink.toolContext());

        // then
        assertThat(result)
                .asInstanceOf(InstanceOfAssertFactories.LIST)
                .containsExactly(
                        new StockShortSummaryRow("B-200", "B-200 품목", 1, 70, null),
                        new StockShortSummaryRow("A-100", "A-100 품목", 2, 50, 10));
    }

    @Test
    void search_orders는_조건을_모두_만족하는_주문을_최근순으로_limit건만_주고_전체_건수를_알려준다() {
        // given
        order(1001, "OO상사", "PRIORITY", "A-100", 1, "STOCK_SHORT", 1);
        order(1002, "OO상사", "PRIORITY", "A-100", 2, "STOCK_SHORT", 2);
        order(1003, "OO상사", "PRIORITY", "A-100", 3, "STOCK_SHORT", 3);
        order(1004, "OO상사", "PRIORITY", "B-200", 4, "STOCK_SHORT", 4);
        order(1005, "△△유통", "NORMAL", "A-100", 5, "STOCK_SHORT", 5);
        order(1006, "OO상사", "PRIORITY", "A-100", 6, "CONFIRMED", 6);

        // when: 상태는 소문자로 와도 받음, 거래처는 부분 일치
        OrderTools.OrderSearchResult result =
                (OrderTools.OrderSearchResult)
                        orderTools.searchOrders(
                                "stock_short", "A-100", "OO", 2, sink.toolContext());

        // then
        assertThat(result.totalCount()).isEqualTo(3);
        assertThat(result.orders()).extracting(r -> r.orderId()).containsExactly(1003L, 1002L);
    }

    @Test
    void search_orders에_없는_상태를_주면_허용값을_알려준다() {
        // when
        Object result = orderTools.searchOrders("보류", null, null, null, sink.toolContext());

        // then
        assertThat(result).isInstanceOf(ToolResults.Failure.class);
        assertThat(((ToolResults.Failure) result).error()).contains("STOCK_SHORT");
    }

    @Test
    void list_stock은_availableBelow보다_가용이_적은_품목만_가용_적은_순으로_준다() {
        // given
        stock("A-100", 70, 20); // 가용 50
        stock("B-200", 10, 7); // 가용 3
        stock("C-300", 5, 0); // 가용 5

        // when
        @SuppressWarnings("unchecked")
        List<StockRow> low = (List<StockRow>) stockTools.listStock(10, sink.toolContext());
        @SuppressWarnings("unchecked")
        List<StockRow> all = (List<StockRow>) stockTools.listStock(null, sink.toolContext());

        // then
        assertThat(low).extracting(StockRow::sku).containsExactly("B-200", "C-300");
        assertThat(all).extracting(StockRow::sku).containsExactly("B-200", "C-300", "A-100");
    }

    // ---- 현황 화면 API ----

    @Test
    void views_API는_도구와_같은_readModel_값을_준다() throws Exception {
        // given
        stock("A-100", 70, 60);
        order(1001, "OO상사", "PRIORITY", "A-100", 20, "STOCK_SHORT", 1);
        order(1002, "OO상사", "PRIORITY", "A-100", 30, "CONFIRMED", 2);

        // when
        JsonNode stocks = getJson("/agent/views/stocks?availableBelow=20");
        JsonNode orders = getJson("/agent/views/orders?status=STOCK_SHORT&size=10");
        JsonNode summary = getJson("/agent/views/stock-short-summary");

        // then
        assertThat(stocks.get(0).get("available").asInt()).isEqualTo(10);
        assertThat(orders.get("totalElements").asLong()).isEqualTo(1);
        assertThat(orders.get("size").asInt()).isEqualTo(10);
        assertThat(orders.get("content").get(0).get("orderId").asLong()).isEqualTo(1001);
        assertThat(orders.get("content").get(0).get("customerGrade").asText())
                .isEqualTo("PRIORITY");
        assertThat(summary.get(0).get("shortQuantity").asLong()).isEqualTo(20);
    }

    @Test
    void views_API에_없는_상태를_주면_400이다() throws Exception {
        // when
        HttpResponse<String> response = get("/agent/views/orders?status=NOPE");

        // then
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(objectMapper.readTree(response.body()).get("code").asText())
                .isEqualTo("VALIDATION_FAILED");
    }

    // ---- 도우미 ----

    record Event(String name, JsonNode data) {}

    private void stock(String sku, int onHand, int reserved) {
        jdbc.update(
                "INSERT INTO readmodel.stock_snapshot (sku, product_name, on_hand, reserved,"
                        + " available, stock_version, updated_at) VALUES (?, ?, ?, ?, ?, 1, ?)",
                sku,
                sku + " 품목",
                onHand,
                reserved,
                onHand - reserved,
                Timestamp.from(T0));
    }

    private void order(
            long orderId,
            String customer,
            String grade,
            String sku,
            int quantity,
            String status,
            int minutesAfterT0) {
        Timestamp at = Timestamp.from(T0.plusSeconds(60L * minutesAfterT0));
        jdbc.update(
                "INSERT INTO readmodel.order_status (order_id, customer_id, customer_name,"
                        + " customer_grade, sku, product_name, quantity, status, short_reason,"
                        + " created_at, updated_at) VALUES (?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                orderId,
                customer,
                grade,
                sku,
                sku + " 품목",
                quantity,
                status,
                "STOCK_SHORT".equals(status) ? "INSUFFICIENT" : null,
                at,
                at);
    }

    private static JsonNode last(JsonNode array) {
        return array.get(array.size() - 1);
    }

    private JsonNode toolResult(JsonNode request) throws Exception {
        JsonNode message = last(request.get("messages"));
        assertThat(message.get("role").asText()).isEqualTo("tool");
        return objectMapper.readTree(message.get("content").asText());
    }

    private UUID startConversation() throws Exception {
        HttpResponse<String> response =
                http.send(
                        HttpRequest.newBuilder(uri("/agent/conversations"))
                                .header("X-Operator-Id", String.valueOf(OPERATOR))
                                .POST(HttpRequest.BodyPublishers.noBody())
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(201);
        return UUID.fromString(
                objectMapper.readTree(response.body()).get("conversationId").asText());
    }

    /** 화면처럼 SSE 로 질문을 보내고 스트림이 닫힐 때까지 읽습니다. */
    private List<Event> send(UUID conversationId, String text, String clientMessageId)
            throws Exception {
        String body =
                objectMapper.writeValueAsString(
                        Map.of("text", text, "clientMessageId", clientMessageId));
        HttpResponse<String> response =
                http.send(
                        HttpRequest.newBuilder(
                                        uri("/agent/conversations/" + conversationId + "/messages"))
                                .timeout(Duration.ofSeconds(30))
                                .header("X-Operator-Id", String.valueOf(OPERATOR))
                                .header("Content-Type", "application/json")
                                .header("Accept", "text/event-stream")
                                .POST(HttpRequest.BodyPublishers.ofString(body))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        List<Event> events = new ArrayList<>();
        for (String block : response.body().split("\n\n")) {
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
