package com.opstalk.agent.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.agent.FakeOpenAiApi;
import com.opstalk.agent.FakeServiceApi;
import com.opstalk.agent.PostgresTestContainer;
import com.opstalk.agent.action.ActionCard;
import com.opstalk.agent.action.ActionStatus;
import com.opstalk.agent.action.ActionType;
import com.opstalk.agent.action.Basis;
import com.opstalk.agent.action.ItemStatus;
import com.opstalk.agent.action.Proposal.Excluded;
import com.opstalk.agent.chat.FakeChatStreamSink;
import com.opstalk.agent.tools.ProposalTools.NotProposedResult;
import com.opstalk.agent.tools.ProposalTools.OrderLineParam;
import com.opstalk.agent.tools.ProposalTools.ProposalSummary;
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
import org.junit.jupiter.api.AfterEach;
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
 * 제안 도구 (docs/08 7.1). 22 완료 기준 중 "상태 안 맞는 주문 제외" + 작업별 원본 검증.
 *
 * <p>도구를 직접 부를 때는 {@link FakeChatStreamSink} 로 화면 이벤트를 받고, 주문·재고 서비스는 {@link FakeServiceApi}. 마지막
 * 테스트는 채팅 API 로 LLM({@link FakeOpenAiApi})이 제안 도구를 부르는 흐름 전체.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresTestContainer.class)
@ActiveProfiles("test")
class ProposalToolsIntegrationTest {

    static final long OPERATOR = 1L;

    /** FakeChatStreamSink.toolContext() 의 대화 ID */
    static final UUID CONVERSATION = UUID.fromString("00000000-0000-0000-0000-000000000001");

    static final FakeOpenAiApi llm = new FakeOpenAiApi();
    static final FakeServiceApi stockService = new FakeServiceApi();
    static final FakeServiceApi orderService = new FakeServiceApi();

    static final List<Basis> BASIS = List.of(new Basis("재고 부족 처리 기준", "3. 재처리 우선순위"));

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
    @Autowired ProposalTools proposalTools;

    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    final FakeChatStreamSink sink = new FakeChatStreamSink();

    @BeforeEach
    void reset() {
        llm.reset();
        stockService.reset();
        orderService.reset();
        jdbc.update("DELETE FROM pending_action_item");
        jdbc.update("DELETE FROM pending_action");
        jdbc.update("DELETE FROM message");
        jdbc.update("DELETE FROM conversation");
        jdbc.update(
                "INSERT INTO conversation (conversation_id, operator_id) VALUES (?, ?)",
                CONVERSATION,
                OPERATOR);
    }

    /** 다른 테스트 클래스가 conversation 을 지울 때 외래 키에 걸리지 않게 */
    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM pending_action_item");
        jdbc.update("DELETE FROM pending_action");
    }

    // ---- RETRY: 완료 기준 "상태 안 맞는 주문 제외" ----

    @Test
    void 재처리_제안은_보류_주문만_카드에_담고_가용을_순서대로_차감해_경고한다() {
        // given: 보류 2건(30 + 40) 에 가용 50, 출고 완료 1건, 없는 주문 1건
        orders(
                List.of(1001L, 1002L, 1003L, 1004L),
                order(1001, "OO상사", "A-100", 30, "STOCK_SHORT"),
                order(1002, "△△유통", "A-100", 40, "STOCK_SHORT"),
                order(1003, "OO상사", "A-100", 5, "SHIPPED"));
        stock("A-100", 50);

        // when
        Object result =
                proposalTools.proposeRetry(
                        List.of(1001L, 1002L, 1003L, 1004L), BASIS, sink.toolContext());

        // then: 화면에 카드 1장, 첫 주문은 담기고 둘째는 남은 20개로 모자라 경고
        assertThat(sink.actions).hasSize(1);
        ActionCard card = sink.actions.get(0);
        assertThat(card.actionType()).isEqualTo(ActionType.RETRY);
        assertThat(card.status()).isEqualTo(ActionStatus.PROPOSED);
        assertThat(card.preview()).isEqualTo("보류 주문 2건을 재처리할까요?");
        assertThat(card.basis()).isEqualTo(BASIS);
        assertThat(card.items())
                .extracting(i -> i.itemNo(), i -> i.displayText(), i -> i.warning())
                .containsExactly(
                        tuple(1, "OO상사 · 주문 1001 · A-100 30개", null),
                        tuple(2, "△△유통 · 주문 1002 · A-100 40개", "가용 20개 → 다시 보류될 수 있음"));
        assertThat(card.items())
                .allSatisfy(
                        i -> {
                            assertThat(i.selected()).isTrue();
                            assertThat(i.status()).isEqualTo(ItemStatus.WAITING);
                        });

        // then: LLM 에는 요약과 제외 이유
        assertThat(result).isInstanceOf(ProposalSummary.class);
        ProposalSummary summary = (ProposalSummary) result;
        assertThat(summary.status()).isEqualTo("WAITING_FOR_CONFIRMATION");
        assertThat(summary.actionId()).isEqualTo(card.actionId());
        assertThat(summary.items()).hasSize(2);
        assertThat(summary.excluded())
                .containsExactly(
                        new Excluded("주문 1003", "현재 상태(출고 완료)에서는 재처리할 수 없음"),
                        new Excluded("주문 1004", "없는 주문"));

        // then: DB 에 PROPOSED, 5분 유효, 실행용 값(params)
        Map<String, Object> row =
                jdbc.queryForMap(
                        "SELECT conversation_id, operator_id, status, version, extract(epoch FROM"
                            + " expires_at - created_at)::int AS ttl_seconds, basis::text AS basis"
                            + " FROM pending_action WHERE action_id = ?",
                        card.actionId());
        assertThat(row.get("conversation_id")).isEqualTo(CONVERSATION);
        assertThat(row.get("operator_id")).isEqualTo(OPERATOR);
        assertThat(row.get("status")).isEqualTo("PROPOSED");
        assertThat(row.get("version")).isEqualTo(0);
        assertThat(row.get("ttl_seconds")).isEqualTo(300);
        assertThat(row.get("basis").toString()).contains("재고 부족 처리 기준");
        assertThat(
                        jdbc.queryForList(
                                "SELECT params->>'orderId' FROM pending_action_item"
                                        + " WHERE action_id = ? ORDER BY item_no",
                                String.class,
                                card.actionId()))
                .containsExactly("1001", "1002");
    }

    @Test
    void 재처리할_수_있는_주문이_없으면_카드를_만들지_않고_이유를_돌려준다() {
        // given
        orders(List.of(1003L), order(1003, "OO상사", "A-100", 5, "CONFIRMED"));

        // when
        Object result = proposalTools.proposeRetry(List.of(1003L), null, sink.toolContext());

        // then
        assertThat(sink.actions).isEmpty();
        assertThat(count()).isZero();
        assertThat(result).isInstanceOf(NotProposedResult.class);
        NotProposedResult r = (NotProposedResult) result;
        assertThat(r.proposed()).isFalse();
        assertThat(r.reason()).isEqualTo("재처리할 수 있는 주문이 없습니다.");
        assertThat(r.excluded()).containsExactly(new Excluded("주문 1003", "현재 상태(확정)에서는 재처리할 수 없음"));
    }

    // ---- SHIP · CANCEL ----

    @Test
    void 출고는_확정_주문만_취소는_처리중_보류_확정_주문만_담는다() {
        // given
        orders(
                List.of(1001L, 1002L, 1003L),
                order(1001, "OO상사", "A-100", 30, "CONFIRMED"),
                order(1002, "OO상사", "A-100", 10, "STOCK_SHORT"),
                order(1003, "OO상사", "A-100", 5, "SHIPPED"));

        // when
        proposalTools.proposeShip(List.of(1001L, 1002L, 1003L), null, sink.toolContext());
        proposalTools.proposeCancel(
                List.of(1001L, 1002L, 1003L), "  거래처 요청  ", null, sink.toolContext());

        // then
        assertThat(sink.actions).hasSize(2);
        ActionCard ship = sink.actions.get(0);
        assertThat(ship.preview()).isEqualTo("확정 주문 1건을 출고할까요?");
        assertThat(ship.items())
                .extracting(i -> i.displayText())
                .containsExactly("OO상사 · 주문 1001 · A-100 30개");
        ActionCard cancel = sink.actions.get(1);
        assertThat(cancel.actionType()).isEqualTo(ActionType.CANCEL);
        assertThat(cancel.items()).hasSize(2);
        assertThat(
                        jdbc.queryForList(
                                "SELECT params->>'memo' FROM pending_action_item WHERE action_id ="
                                        + " ?",
                                String.class,
                                cancel.actionId()))
                .containsOnly("거래처 요청");
    }

    // ---- ORDER ----

    @Test
    void 주문_제안은_거래처와_품목을_원본으로_확인하고_가용이_모자라면_경고한다() {
        // given: 이름이 정확히 같은 거래처 하나 + 비슷한 이름 하나, 가용 50 에 30 + 30
        orderService.willReturn(
                "/customers?name=OO상사",
                200,
                """
                [{"customerId":1,"name":"OO상사","grade":"PRIORITY"},
                 {"customerId":7,"name":"OO상사 2공장","grade":"NORMAL"}]\
                """);
        stock("A-100", 50);

        // when
        Object result =
                proposalTools.proposeOrder(
                        "OO상사",
                        List.of(new OrderLineParam("A-100", 30), new OrderLineParam(" A-100 ", 30)),
                        null,
                        sink.toolContext());

        // then
        assertThat(result).isInstanceOf(ProposalSummary.class);
        ActionCard card = sink.actions.get(0);
        assertThat(card.preview()).isEqualTo("OO상사 주문 2건을 등록할까요?");
        assertThat(card.items())
                .extracting(i -> i.displayText(), i -> i.warning())
                .containsExactly(
                        tuple("OO상사 · A-100 무선 바코드 스캐너 · 30개", null),
                        tuple("OO상사 · A-100 무선 바코드 스캐너 · 30개", "가용 20개 → 보류될 수 있음"));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT params::text FROM pending_action_item"
                                        + " WHERE action_id = ? AND item_no = 1",
                                String.class,
                                card.actionId()))
                .contains("\"customerId\": 1")
                .contains("\"sku\": \"A-100\"")
                .contains("\"productName\": \"무선 바코드 스캐너\"")
                .contains("\"qty\": 30")
                .doesNotContain("orderId");
    }

    @Test
    void 거래처가_여러_개에_맞으면_카드를_만들지_않고_후보를_돌려준다() {
        // given
        orderService.willReturn(
                "/customers?name=OO",
                200,
                """
                [{"customerId":1,"name":"OO상사","grade":"PRIORITY"},
                 {"customerId":2,"name":"OO유통","grade":"NORMAL"}]\
                """);

        // when
        Object result =
                proposalTools.proposeOrder(
                        "OO", List.of(new OrderLineParam("A-100", 3)), null, sink.toolContext());

        // then
        assertThat(sink.actions).isEmpty();
        assertThat(count()).isZero();
        NotProposedResult r = (NotProposedResult) result;
        assertThat(r.reason()).contains("여러 개");
        assertThat(r.candidates()).extracting(c -> c.name()).containsExactly("OO상사", "OO유통");
    }

    @Test
    void 없는_품목이나_수량_0이면_주문_카드를_만들지_않는다() {
        // given
        orderService.willReturn(
                "/customers?name=OO상사",
                200,
                "[{\"customerId\":1,\"name\":\"OO상사\",\"grade\":\"PRIORITY\"}]");

        // when
        Object unknown =
                proposalTools.proposeOrder(
                        "OO상사", List.of(new OrderLineParam("A-999", 3)), null, sink.toolContext());
        Object zero =
                proposalTools.proposeOrder(
                        "OO상사", List.of(new OrderLineParam("A-100", 0)), null, sink.toolContext());

        // then
        assertThat(((NotProposedResult) unknown).reason()).contains("A-999");
        assertThat(((NotProposedResult) zero).reason()).contains("1 이상의 수량");
        assertThat(sink.actions).isEmpty();
        assertThat(count()).isZero();
    }

    // ---- RECEIVE ----

    @Test
    void 입고_제안은_품목이_있으면_카드_1장() {
        // given
        stock("A-100", 0);

        // when
        proposalTools.proposeReceive("A-100", 50, "정기 입고", null, sink.toolContext());
        Object unknown = proposalTools.proposeReceive("A-999", 50, null, null, sink.toolContext());

        // then
        assertThat(sink.actions).hasSize(1);
        ActionCard card = sink.actions.get(0);
        assertThat(card.preview()).isEqualTo("A-100 50개를 입고할까요?");
        assertThat(card.items())
                .extracting(i -> i.displayText())
                .containsExactly("A-100 무선 바코드 스캐너 · 50개 입고");
        assertThat(((NotProposedResult) unknown).reason()).contains("A-999");
    }

    // ---- 채팅 흐름 ----

    @Test
    void 채팅에서_LLM이_제안_도구를_부르면_카드가_화면에_가고_답변에_카드가_연결된다() throws Exception {
        // given
        orders(List.of(1001L), order(1001, "OO상사", "A-100", 30, "STOCK_SHORT"));
        stock("A-100", 50);
        llm.willCallTool("propose_retry", "{\"orderIds\":[1001]}");
        llm.willAnswer("아래 내용으로 진행할까요?");
        UUID conversationId = startConversation();

        // when
        List<Event> events = send(conversationId, "보류 주문 1001 재처리해줘", "c-1");

        // then: 도구 진행 → 카드 → 도구 끝 → 답변 → 완료
        assertThat(events)
                .extracting(Event::name)
                .containsExactly("tool", "action", "tool", "token", "done");
        assertThat(events.get(0).data().get("label").asText()).isEqualTo(ProposalTools.LABEL);
        JsonNode card = events.get(1).data();
        assertThat(card.get("actionType").asText()).isEqualTo("RETRY");
        assertThat(card.get("items").get(0).get("displayText").asText())
                .isEqualTo("OO상사 · 주문 1001 · A-100 30개");

        // then: LLM 은 실행되지 않았다는 요약을 받고, 답변 메시지에 카드 ID 가 저장됨
        JsonNode toolMessage = llm.requests().get(1).get("messages");
        JsonNode result =
                objectMapper.readTree(
                        toolMessage.get(toolMessage.size() - 1).get("content").asText());
        assertThat(result.get("status").asText()).isEqualTo("WAITING_FOR_CONFIRMATION");
        assertThat(result.get("instruction").asText()).contains("아직 실행되지 않았다");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT action_id FROM message WHERE conversation_id = ?"
                                        + " AND role = 'ASSISTANT'",
                                UUID.class,
                                conversationId))
                .isEqualTo(UUID.fromString(card.get("actionId").asText()));

        // then: 새로고침해도 대화 기록의 답변에 카드가 붙어 복원됨
        HttpResponse<String> history =
                http.send(
                        HttpRequest.newBuilder(
                                        uri("/agent/conversations/" + conversationId + "/messages"))
                                .header("X-Operator-Id", String.valueOf(OPERATOR))
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        JsonNode restored = objectMapper.readTree(history.body());
        assertThat(restored.get(0).get("action").isNull()).isTrue(); // 질문
        assertThat(restored.get(1).get("action").get("actionId").asText())
                .isEqualTo(card.get("actionId").asText());
        assertThat(restored.get(1).get("action").get("status").asText()).isEqualTo("PROPOSED");
    }

    // ---- 도우미 ----

    private void orders(List<Long> ids, String... orders) {
        String query =
                "/orders?ids="
                        + String.join(",", ids.stream().map(String::valueOf).toList())
                        + "&size="
                        + ids.size();
        orderService.willReturn(
                query,
                200,
                "{\"content\":["
                        + String.join(",", orders)
                        + "],\"page\":0,\"size\":"
                        + ids.size()
                        + ",\"totalElements\":"
                        + orders.length
                        + "}");
    }

    private static String order(
            long orderId, String customerName, String sku, int quantity, String status) {
        return """
        {"orderId":%d,"customerId":1,"customerName":"%s","sku":"%s","productName":"무선 바코드 스캐너",
         "quantity":%d,"status":"%s","shortReason":null,"retryCount":0,"channel":"MANUAL",
         "createdBy":1,"createdAt":"2026-12-03T05:00:00Z","updatedAt":"2026-12-03T05:00:00Z"}\
        """
                .formatted(orderId, customerName, sku, quantity, status);
    }

    private void stock(String sku, int available) {
        stockService.willReturn(
                "/stocks/" + sku,
                200,
                """
                {"sku":"%s","productName":"무선 바코드 스캐너","onHand":%d,"reserved":0,"available":%d,
                 "updatedAt":"2026-12-03T05:00:00Z"}\
                """
                        .formatted(sku, available, available));
    }

    private int count() {
        return jdbc.queryForObject("SELECT count(*) FROM pending_action", Integer.class);
    }

    record Event(String name, JsonNode data) {}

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

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
