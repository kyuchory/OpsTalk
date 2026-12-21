package com.opstalk.agent.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.agent.FakeServiceApi;
import com.opstalk.agent.FakeServiceApi.Request;
import com.opstalk.agent.PostgresTestContainer;
import com.opstalk.agent.action.ActionService;
import com.opstalk.agent.action.ActionType;
import com.opstalk.agent.action.Basis;
import com.opstalk.agent.action.ItemParams;
import com.opstalk.agent.action.PendingAction;
import com.opstalk.agent.action.PendingAction.Line;
import com.opstalk.agent.action.PendingActionRepository;
import com.opstalk.agent.conversation.Message;
import com.opstalk.agent.conversation.MessageRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 확인 후 실행 (docs/06 6장, docs/07 5장). 22 완료 기준: 동시 확인 2회 → 1회 실행 / 일부 실패 → PARTIAL → retry-failed /
 * 만료 → 409 / 남의 카드 → 403.
 *
 * <p>주문·재고 서비스는 {@link FakeServiceApi}. 받은 요청의 멱등성 키·운영자 ID·본문으로 실제로 무엇을 몇 번 불렀는지 확인합니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresTestContainer.class)
@ActiveProfiles("test")
class ActionIntegrationTest {

    static final long OPERATOR = 1L;
    static final long OTHER_OPERATOR = 2L;
    static final UUID CONVERSATION = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

    static final FakeServiceApi stockService = new FakeServiceApi();
    static final FakeServiceApi orderService = new FakeServiceApi();

    @DynamicPropertySource
    static void urls(DynamicPropertyRegistry registry) {
        registry.add("services.stock-url", stockService::baseUrl);
        registry.add("services.order-url", orderService::baseUrl);
    }

    @AfterAll
    static void stop() {
        stockService.stop();
        orderService.stop();
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper objectMapper;
    @Autowired PendingActionRepository actions;
    @Autowired ActionService actionService;
    @Autowired MessageRepository messages;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired MeterRegistry meterRegistry;

    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void reset() {
        stockService.reset();
        orderService.reset();
        cleanUp();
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
        jdbc.update("DELETE FROM idempotency_record");
    }

    // ---- 기본 흐름 ----

    @Test
    void 확인하면_항목마다_멱등성_키와_운영자로_서비스를_부르고_DONE_이_된다() throws Exception {
        UUID id = retryAction(1001, 1002);
        retryOk(1001);
        retryOk(1002);

        HttpResponse<String> res = confirm(id, OPERATOR, "confirm:" + id, null);

        assertThat(res.statusCode()).isEqualTo(200);
        JsonNode body = json(res);
        assertThat(body.get("actionId").asText()).isEqualTo(id.toString());
        assertThat(body.get("status").asText()).isEqualTo("DONE");
        assertThat(items(body))
                .containsExactly(tuple(1, "DONE", "1001", null), tuple(2, "DONE", "1002", null));

        // 서비스 호출: 항목당 한 번, 키 = actionId:itemNo, 운영자 = 확인한 사람
        List<Request> calls =
                orderService.requests().stream().filter(r -> r.method().equals("POST")).toList();
        assertThat(calls)
                .extracting(Request::pathAndQuery, Request::idempotencyKey, Request::operatorId)
                .containsExactly(
                        tuple("/orders/1001/retry", id + ":1", "1"),
                        tuple("/orders/1002/retry", id + ":2", "1"));
        assertThat(calls).allMatch(r -> r.traceId() != null && !r.traceId().isBlank());

        // DB: 확인한 운영자·시각 기록
        assertThat(
                        jdbc.queryForMap(
                                "SELECT status, confirmed_by, confirmed_at IS NOT NULL AS at"
                                        + " FROM pending_action WHERE action_id = ?",
                                id))
                .containsEntry("status", "DONE")
                .containsEntry("confirmed_by", OPERATOR)
                .containsEntry("at", true);

        // 카드 최신 상태 조회
        JsonNode card = json(get(id, OPERATOR));
        assertThat(card.get("status").asText()).isEqualTo("DONE");
        assertThat(card.get("items").get(0).get("resultRef").asText()).isEqualTo("1001");
    }

    @Test
    void 체크_해제한_항목은_SKIPPED_로_남고_실행하지_않는다() throws Exception {
        UUID id = retryAction(1001, 1002);
        retryOk(1002);

        HttpResponse<String> res = confirm(id, OPERATOR, "k-skip", "{\"selectedItemNos\":[2]}");

        assertThat(res.statusCode()).isEqualTo(200);
        JsonNode body = json(res);
        assertThat(body.get("status").asText()).isEqualTo("DONE");
        assertThat(items(body))
                .containsExactly(tuple(1, "SKIPPED", null, null), tuple(2, "DONE", "1002", null));
        assertThat(orderService.requests("POST", "/orders/1001/retry")).isEmpty();
        assertThat(json(get(id, OPERATOR)).get("items").get(0).get("selected").asBoolean())
                .isFalse();
    }

    @Test
    void 선택_항목이_비었거나_없는_번호면_400_이고_카드는_그대로다() throws Exception {
        UUID id = retryAction(1001);

        HttpResponse<String> empty = confirm(id, OPERATOR, "k-empty", "{\"selectedItemNos\":[]}");
        HttpResponse<String> unknown =
                confirm(id, OPERATOR, "k-unknown", "{\"selectedItemNos\":[9]}");

        assertThat(empty.statusCode()).isEqualTo(400);
        assertThat(json(empty).get("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(unknown.statusCode()).isEqualTo(400);
        assertThat(status(id)).isEqualTo("PROPOSED");
        assertThat(orderService.requests()).isEmpty();
    }

    @Test
    void 작업_종류별로_서비스_쓰기_API_를_부른다() throws Exception {
        // ORDER: 등록 본문 + 채널 MANUAL, 결과 = 주문 ID
        UUID order =
                save(
                        ActionType.ORDER,
                        List.of(line(ItemParams.order(7, "A-100", "무선 바코드 스캐너", 30))),
                        Instant.now());
        orderService.willReturn(
                "POST",
                "/orders",
                202,
                "{\"orderId\":2001,\"status\":\"PENDING\",\"createdAt\":\"2026-12-09T00:00:00Z\"}");
        assertThat(items(json(confirm(order, OPERATOR, "k-order", null))))
                .containsExactly(tuple(1, "DONE", "2001", null));
        JsonNode created =
                objectMapper.readTree(orderService.requests("POST", "/orders").get(0).body());
        assertThat(created.get("customerId").asLong()).isEqualTo(7);
        assertThat(created.get("sku").asText()).isEqualTo("A-100");
        assertThat(created.get("productName").asText()).isEqualTo("무선 바코드 스캐너");
        assertThat(created.get("quantity").asInt()).isEqualTo(30);
        assertThat(created.get("channel").asText()).isEqualTo("MANUAL");

        // RECEIVE: 입고 본문, 결과 = 입고 ID
        UUID receive =
                save(
                        ActionType.RECEIVE,
                        List.of(line(ItemParams.receive("A-100", 50, "오전 입고"))),
                        Instant.now());
        stockService.willReturn(
                "POST",
                "/stocks/A-100/receipts",
                201,
                "{\"receiptId\":12,\"sku\":\"A-100\",\"quantity\":50,"
                        + "\"snapshot\":{\"onHand\":70,\"reserved\":20,\"available\":50}}");
        assertThat(items(json(confirm(receive, OPERATOR, "k-receive", null))))
                .containsExactly(tuple(1, "DONE", "12", null));
        Request receipt = stockService.requests("POST", "/stocks/A-100/receipts").get(0);
        assertThat(objectMapper.readTree(receipt.body()).get("quantity").asInt()).isEqualTo(50);
        assertThat(objectMapper.readTree(receipt.body()).get("memo").asText()).isEqualTo("오전 입고");
        assertThat(receipt.idempotencyKey()).isEqualTo(receive + ":1");

        // SHIP·CANCEL
        UUID ship =
                save(
                        ActionType.SHIP,
                        List.of(line(ItemParams.forOrder(1003, null))),
                        Instant.now());
        orderService.willReturn(
                "POST", "/orders/1003/ship", 200, "{\"orderId\":1003,\"status\":\"SHIPPED\"}");
        assertThat(items(json(confirm(ship, OPERATOR, "k-ship", null))))
                .containsExactly(tuple(1, "DONE", "1003", null));

        UUID cancel =
                save(
                        ActionType.CANCEL,
                        List.of(line(ItemParams.forOrder(1004, "거래처 요청"))),
                        Instant.now());
        orderService.willReturn(
                "POST",
                "/orders/1004/cancel",
                200,
                "{\"orderId\":1004,\"status\":\"CANCELLED\",\"previousStatus\":\"CONFIRMED\"}");
        assertThat(items(json(confirm(cancel, OPERATOR, "k-cancel", null))))
                .containsExactly(tuple(1, "DONE", "1004", null));
        assertThat(
                        objectMapper
                                .readTree(
                                        orderService
                                                .requests("POST", "/orders/1004/cancel")
                                                .get(0)
                                                .body())
                                .get("memo")
                                .asText())
                .isEqualTo("거래처 요청");
    }

    // ---- 완료 기준: 일부 실패 → PARTIAL → retry-failed ----

    @Test
    void 일부_실패하면_PARTIAL_이고_실패_항목만_같은_키로_다시_실행한다() throws Exception {
        UUID id = retryAction(1001, 1002, 1003);
        retryOk(1001);
        orderService.willReturn(
                "POST",
                "/orders/1002/retry",
                409,
                "{\"code\":\"INVALID_ORDER_STATE\",\"message\":\"주문 1002는 이미 CANCELLED 상태입니다.\","
                        + "\"traceId\":\"t\"}");
        orderService.willReturn(
                "POST",
                "/orders/1003/retry",
                500,
                "{\"code\":\"INTERNAL_ERROR\",\"message\":\"x\"}");

        JsonNode first = json(confirm(id, OPERATOR, "confirm:" + id, null));

        assertThat(first.get("status").asText()).isEqualTo("PARTIAL");
        assertThat(items(first))
                .containsExactly(
                        tuple(1, "DONE", "1001", null),
                        tuple(2, "FAILED", null, "INVALID_ORDER_STATE"),
                        tuple(3, "FAILED", null, "DOWNSTREAM_FAILED"));
        assertThat(first.get("items").get(1).get("errorMessage").asText())
                .isEqualTo("주문 1002는 이미 CANCELLED 상태입니다.");
        assertThat(first.get("items").get(2).get("errorMessage").asText()).contains("주문 서비스");

        // 재시도 1: 1003 은 복구, 1002 는 여전히 거절 → PARTIAL
        retryOk(1003);
        JsonNode second = json(retryFailed(id, OPERATOR, "retry-1:" + id));

        assertThat(second.get("status").asText()).isEqualTo("PARTIAL");
        assertThat(items(second))
                .containsExactly(
                        tuple(1, "DONE", "1001", null),
                        tuple(2, "FAILED", null, "INVALID_ORDER_STATE"),
                        tuple(3, "DONE", "1003", null));
        assertThat(orderService.requests("POST", "/orders/1001/retry"))
                .hasSize(1); // 성공 항목은 다시 안 부름
        assertThat(orderService.requests("POST", "/orders/1003/retry"))
                .extracting(Request::idempotencyKey)
                .containsExactly(id + ":3", id + ":3"); // 같은 키 → 서비스가 두 번 처리하지 않음

        // 재시도 2: 전부 성공 → DONE, 이후 재시도는 409
        retryOk(1002);
        assertThat(json(retryFailed(id, OPERATOR, "retry-2:" + id)).get("status").asText())
                .isEqualTo("DONE");
        HttpResponse<String> again = retryFailed(id, OPERATOR, "retry-3:" + id);
        assertThat(again.statusCode()).isEqualTo(409);
        assertThat(json(again).get("code").asText()).isEqualTo("ACTION_ALREADY_HANDLED");
    }

    @Test
    void 전부_실패하면_FAILED_이고_재시도할_수_있다() throws Exception {
        UUID id = retryAction(1001);
        // 서비스 장애 (5xx) → DOWNSTREAM_FAILED
        orderService.willReturn("POST", "/orders/1001/retry", 503, "unavailable");

        JsonNode first = json(confirm(id, OPERATOR, "k1", null));
        assertThat(first.get("status").asText()).isEqualTo("FAILED");

        retryOk(1001);
        assertThat(json(retryFailed(id, OPERATOR, "k2")).get("status").asText()).isEqualTo("DONE");
    }

    @Test
    void 실행_시간을_작업_종류와_결과_상태별로_기록한다() throws Exception {
        // given: 성공 카드 하나, 서비스 장애로 실패하는 카드 하나
        UUID done = retryAction(1001);
        retryOk(1001);
        UUID failed = retryAction(1002);
        orderService.willReturn("POST", "/orders/1002/retry", 503, "unavailable");
        long doneBefore = executionCount("DONE");
        long failedBefore = executionCount("FAILED");

        // when
        confirm(done, OPERATOR, "metric-1", null);
        confirm(failed, OPERATOR, "metric-2", null);

        // then
        assertThat(executionCount("DONE")).isEqualTo(doneBefore + 1);
        assertThat(executionCount("FAILED")).isEqualTo(failedBefore + 1);
    }

    private long executionCount(String status) {
        Timer timer =
                meterRegistry
                        .find("opstalk.action.execution")
                        .tag("type", "RETRY")
                        .tag("status", status)
                        .timer();
        return timer == null ? 0 : timer.count();
    }

    // ---- 완료 기준: 동시 확인 2회 → 1회 실행 ----

    @Test
    void 동시에_두_번_확인하면_한_번만_실행되고_다른_요청은_409() throws Exception {
        UUID id = retryAction(1001, 1002);
        retryOk(1001);
        retryOk(1002);
        orderService.delayEachResponse(Duration.ofMillis(300)); // 실행 구간을 겹치게

        CountDownLatch start = new CountDownLatch(1);
        List<CompletableFuture<HttpResponse<String>>> clicks = new ArrayList<>();
        for (String key : List.of("tab-a", "tab-b")) {
            clicks.add(
                    CompletableFuture.supplyAsync(
                            () -> {
                                try {
                                    start.await();
                                    return confirm(id, OPERATOR, key, null);
                                } catch (Exception e) {
                                    throw new IllegalStateException(e);
                                }
                            }));
        }
        start.countDown();
        List<Integer> codes = new ArrayList<>();
        for (CompletableFuture<HttpResponse<String>> click : clicks) {
            HttpResponse<String> res = click.get();
            codes.add(res.statusCode());
            if (res.statusCode() == 409) {
                assertThat(json(res).get("code").asText()).isEqualTo("ACTION_ALREADY_HANDLED");
            }
        }

        assertThat(codes).containsExactlyInAnyOrder(200, 409);
        assertThat(orderService.requests("POST", "/orders/1001/retry")).hasSize(1);
        assertThat(orderService.requests("POST", "/orders/1002/retry")).hasSize(1);
        assertThat(status(id)).isEqualTo("DONE");
    }

    /**
     * 위 테스트는 두 요청의 타이밍에 따라 상태 검사(EXECUTING 을 봄) 또는 버전 충돌 중 하나로 걸러집니다. 버전 충돌 쪽을 확실히 확인: 같은 버전을 읽은 두
     * 트랜잭션 중 늦게 커밋하는 쪽이 {@code ActionService} 가 409 로 바꾸는 예외를 받아야 합니다.
     */
    @Test
    void 같은_버전을_읽은_두_트랜잭션_중_늦은_쪽은_버전_충돌로_실패한다() {
        UUID id = retryAction(1001);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        assertThatThrownBy(
                        () ->
                                tx.executeWithoutResult(
                                        outer -> {
                                            PendingAction stale =
                                                    actions.findById(id).orElseThrow();
                                            // 그사이 다른 요청이 먼저 확인해 커밋
                                            tx.executeWithoutResult(
                                                    inner ->
                                                            actions.findById(id)
                                                                    .orElseThrow()
                                                                    .startExecution(
                                                                            OPERATOR,
                                                                            null,
                                                                            Instant.now()));
                                            // 늦은 요청: 읽어 둔 PROPOSED 기준으로 바꾸고 커밋
                                            stale.startExecution(OPERATOR, null, Instant.now());
                                        }))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(status(id)).isEqualTo("EXECUTING");
    }

    @Test
    void 같은_키로_다시_보내면_실행하지_않고_처음_응답을_돌려준다() throws Exception {
        UUID id = retryAction(1001);
        retryOk(1001);

        HttpResponse<String> first = confirm(id, OPERATOR, "confirm:" + id, null);
        HttpResponse<String> again = confirm(id, OPERATOR, "confirm:" + id, null);

        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(json(again)).isEqualTo(json(first));
        assertThat(again.headers().firstValue("Idempotent-Replayed")).contains("true");
        assertThat(orderService.requests("POST", "/orders/1001/retry")).hasSize(1);
    }

    @Test
    void 멱등성_키가_없으면_400() throws Exception {
        UUID id = retryAction(1001);

        HttpResponse<String> res = send(post(id, "confirm", OPERATOR, null, null));

        assertThat(res.statusCode()).isEqualTo(400);
        assertThat(json(res).get("code").asText()).isEqualTo("IDEMPOTENCY_KEY_REQUIRED");
        assertThat(status(id)).isEqualTo("PROPOSED");
    }

    // ---- 완료 기준: 만료 → 409 ----

    @Test
    void 확인_시간이_지나면_409_이고_EXPIRED_로_남으며_실행하지_않는다() throws Exception {
        UUID id =
                save(
                        ActionType.RETRY,
                        List.of(line(ItemParams.forOrder(1001, null))),
                        Instant.now().minus(Duration.ofMinutes(6)));
        retryOk(1001);

        HttpResponse<String> res = confirm(id, OPERATOR, "k-expired", null);

        assertThat(res.statusCode()).isEqualTo(409);
        assertThat(json(res).get("code").asText()).isEqualTo("ACTION_EXPIRED");
        assertThat(status(id)).isEqualTo("EXPIRED");
        assertThat(orderService.requests()).isEmpty();
    }

    @Test
    void 정리_스케줄러는_시간이_지난_제안만_만료시킨다() {
        UUID old =
                save(
                        ActionType.RETRY,
                        List.of(line(ItemParams.forOrder(1001, null))),
                        Instant.now().minus(Duration.ofMinutes(6)));
        UUID fresh = retryAction(1002);

        assertThat(actionService.expireOverdue()).isEqualTo(1);

        assertThat(status(old)).isEqualTo("EXPIRED");
        assertThat(status(fresh)).isEqualTo("PROPOSED");
    }

    // ---- 완료 기준: 남의 카드 → 403 ----

    @Test
    void 다른_운영자는_카드를_보거나_확인_거절할_수_없다() throws Exception {
        UUID id = retryAction(1001);

        HttpResponse<String> view = get(id, OTHER_OPERATOR);
        HttpResponse<String> ok = confirm(id, OTHER_OPERATOR, "k-other", null);
        HttpResponse<String> no = reject(id, OTHER_OPERATOR, "k-other-reject");

        assertThat(List.of(view.statusCode(), ok.statusCode(), no.statusCode())).containsOnly(403);
        assertThat(json(ok).get("code").asText()).isEqualTo("FORBIDDEN");
        assertThat(status(id)).isEqualTo("PROPOSED");
        assertThat(orderService.requests()).isEmpty();
    }

    @Test
    void 없는_작업은_404_운영자_헤더가_없으면_401() throws Exception {
        HttpResponse<String> missing = get(UUID.randomUUID(), OPERATOR);
        HttpResponse<String> anonymous =
                send(HttpRequest.newBuilder(uri(retryAction(1001), "")).GET());

        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(json(missing).get("code").asText()).isEqualTo("ACTION_NOT_FOUND");
        assertThat(anonymous.statusCode()).isEqualTo(401);
    }

    // ---- 거절 ----

    @Test
    void 거절하면_REJECTED_이고_이후_확인은_409() throws Exception {
        UUID id = retryAction(1001);

        HttpResponse<String> res = reject(id, OPERATOR, "reject:" + id);

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(json(res).get("status").asText()).isEqualTo("REJECTED");
        assertThat(status(id)).isEqualTo("REJECTED");
        HttpResponse<String> late = confirm(id, OPERATOR, "confirm:" + id, null);
        assertThat(late.statusCode()).isEqualTo(409);
        assertThat(json(late).get("code").asText()).isEqualTo("ACTION_ALREADY_HANDLED");
        assertThat(orderService.requests()).isEmpty();
    }

    // ---- 대화 기록 (새로고침 복원) ----

    @Test
    void 대화_기록의_답변에는_카드의_최신_상태가_붙는다() throws Exception {
        UUID id = retryAction(1001);
        messages.save(Message.assistant(CONVERSATION, "재처리할까요?", id, Instant.now()));
        retryOk(1001);
        confirm(id, OPERATOR, "confirm:" + id, null);

        HttpResponse<String> res =
                send(
                        HttpRequest.newBuilder(
                                        URI.create(
                                                "http://localhost:"
                                                        + port
                                                        + "/agent/conversations/"
                                                        + CONVERSATION
                                                        + "/messages"))
                                .header("X-Operator-Id", String.valueOf(OPERATOR))
                                .GET());

        assertThat(res.statusCode()).isEqualTo(200);
        JsonNode answer = json(res).get(0);
        assertThat(answer.get("text").asText()).isEqualTo("재처리할까요?");
        JsonNode card = answer.get("action");
        assertThat(card.get("actionId").asText()).isEqualTo(id.toString());
        assertThat(card.get("status").asText()).isEqualTo("DONE"); // 제안 당시가 아니라 지금 상태
        assertThat(card.get("items").get(0).get("resultRef").asText()).isEqualTo("1001");
        assertThat(card.get("basis").get(0).get("source").asText()).isEqualTo("재고 부족 처리 기준");
    }

    // ---- EXECUTING 잔류 복구 ----

    @Test
    void 오래_EXECUTING_에_남은_작업은_같은_키로_다시_실행해_마무리한다() {
        UUID stuck = retryAction(1001);
        UUID running = retryAction(1002);
        markExecuting(stuck, Duration.ofMinutes(20)); // 서버가 죽어 남은 작업
        markExecuting(running, Duration.ofSeconds(10)); // 지금 실행 중일 수 있는 작업
        retryOk(1001);
        retryOk(1002);

        assertThat(actionService.recoverStuck()).isEqualTo(1);

        assertThat(status(stuck)).isEqualTo("DONE");
        assertThat(status(running)).isEqualTo("EXECUTING");
        assertThat(orderService.requests("POST", "/orders/1001/retry"))
                .extracting(Request::idempotencyKey, Request::operatorId)
                .containsExactly(tuple(stuck + ":1", "1"));
        assertThat(orderService.requests("POST", "/orders/1002/retry")).isEmpty();
    }

    // ---- 준비 ----

    UUID retryAction(long... orderIds) {
        List<Line> lines = new ArrayList<>();
        for (long orderId : orderIds) {
            lines.add(line(ItemParams.forOrder(orderId, null)));
        }
        return save(ActionType.RETRY, lines, Instant.now());
    }

    UUID save(ActionType type, List<Line> lines, Instant proposedAt) {
        PendingAction action =
                PendingAction.propose(
                        CONVERSATION,
                        OPERATOR,
                        type,
                        "테스트 카드",
                        lines,
                        List.of(new Basis("재고 부족 처리 기준", "3. 재처리 우선순위")),
                        proposedAt,
                        Duration.ofMinutes(5));
        return actions.save(action).getActionId();
    }

    static Line line(ItemParams params) {
        return new Line(params, "항목", null);
    }

    void retryOk(long orderId) {
        orderService.willReturn(
                "POST",
                "/orders/" + orderId + "/retry",
                202,
                "{\"orderId\":" + orderId + ",\"status\":\"PENDING\",\"retryCount\":1}");
    }

    void markExecuting(UUID id, Duration ago) {
        jdbc.update(
                "UPDATE pending_action SET status = 'EXECUTING', confirmed_by = ?,"
                        + " confirmed_at = now() - make_interval(secs => ?), version = version + 1"
                        + " WHERE action_id = ?",
                OPERATOR,
                (double) ago.toSeconds(),
                id);
    }

    String status(UUID id) {
        return jdbc.queryForObject(
                "SELECT status FROM pending_action WHERE action_id = ?", String.class, id);
    }

    /** (itemNo, status, resultRef, errorCode) */
    static List<org.assertj.core.groups.Tuple> items(JsonNode body) {
        List<org.assertj.core.groups.Tuple> out = new ArrayList<>();
        for (JsonNode i : body.get("items")) {
            out.add(
                    tuple(
                            i.get("itemNo").asInt(),
                            i.get("status").asText(),
                            i.hasNonNull("resultRef") ? i.get("resultRef").asText() : null,
                            i.hasNonNull("errorCode") ? i.get("errorCode").asText() : null));
        }
        return out;
    }

    // ---- HTTP ----

    HttpResponse<String> get(UUID id, long operatorId) throws Exception {
        return send(
                HttpRequest.newBuilder(uri(id, ""))
                        .header("X-Operator-Id", String.valueOf(operatorId))
                        .GET());
    }

    HttpResponse<String> confirm(UUID id, long operatorId, String key, String body)
            throws Exception {
        return send(post(id, "/confirm", operatorId, key, body));
    }

    HttpResponse<String> reject(UUID id, long operatorId, String key) throws Exception {
        return send(post(id, "/reject", operatorId, key, null));
    }

    HttpResponse<String> retryFailed(UUID id, long operatorId, String key) throws Exception {
        return send(post(id, "/retry-failed", operatorId, key, null));
    }

    HttpRequest.Builder post(UUID id, String path, long operatorId, String key, String body) {
        HttpRequest.Builder b =
                HttpRequest.newBuilder(uri(id, path.startsWith("/") ? path : "/" + path))
                        .header("X-Operator-Id", String.valueOf(operatorId));
        if (key != null) {
            b.header("Idempotency-Key", key);
        }
        if (body == null) {
            return b.POST(HttpRequest.BodyPublishers.noBody());
        }
        return b.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
    }

    URI uri(UUID id, String path) {
        return URI.create("http://localhost:" + port + "/agent/actions/" + id + path);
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
