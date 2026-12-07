package com.opstalk.order.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventTypes;
import com.opstalk.common.event.payload.OrderCancelledPayload;
import com.opstalk.common.event.payload.OrderRetryRequestedPayload;
import com.opstalk.common.event.payload.OrderShippedPayload;
import com.opstalk.common.event.type.CancelReason;
import com.opstalk.common.event.type.OrderChannel;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.event.type.StockShortReason;
import com.opstalk.common.idempotency.IdempotencyExecutor;
import com.opstalk.common.web.ErrorResponse;
import com.opstalk.common.web.OperatorContext;
import com.opstalk.order.KafkaTestContainer;
import com.opstalk.order.PostgresTestContainer;
import com.opstalk.order.api.response.OrderCancelResponse;
import com.opstalk.order.api.response.OrderRetryResponse;
import com.opstalk.order.api.response.OrderShipResponse;
import com.opstalk.order.domain.Customer;
import com.opstalk.order.domain.Order;
import com.opstalk.order.infra.CustomerRepository;
import com.opstalk.order.infra.OrderRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 출고·취소·재처리 API (docs/06 3장). 12 완료 기준: 허용 상태별 성공, 불허 상태 409 / 같은 주문 출고·취소 동시 요청 → 하나만 성공 / 같은 키 2회
 * → 1회 / 잠금 대기 초과 → 409 ORDER_BUSY
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresTestContainer.class, KafkaTestContainer.class})
@ActiveProfiles("test")
class OrderCommandIntegrationTest {

    static final Instant AT = Instant.parse("2026-12-03T05:00:00Z");

    @Autowired TestRestTemplate rest;
    @Autowired JdbcTemplate jdbc;
    @Autowired OrderRepository orders;
    @Autowired CustomerRepository customers;
    @Autowired EnvelopeReader envelopeReader;
    @Autowired TransactionTemplate tx;

    Customer customer; // OO상사 (V2 시드)

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM orders");
        jdbc.update("DELETE FROM outbox");
        jdbc.update("DELETE FROM idempotency_record");
        customer =
                customers.findAll().stream()
                        .filter(c -> c.getName().equals("OO상사"))
                        .findFirst()
                        .orElseThrow();
    }

    // ---- 출고 ----

    @Test
    void 확정된_주문을_출고하면_200_SHIPPED_이고_OrderShipped를_발행한다() {
        // given
        long orderId = save(OrderStatus.CONFIRMED);

        // when
        ResponseEntity<OrderShipResponse> res =
                post(orderId, "ship", newKey(), null, OrderShipResponse.class);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        assertThat(res.getBody()).isEqualTo(new OrderShipResponse(orderId, OrderStatus.SHIPPED));
        assertThat(status(orderId)).isEqualTo(OrderStatus.SHIPPED);
        assertThat(outboxTypes(orderId)).containsExactly(EventTypes.ORDER_SHIPPED);
        assertThat(outboxPayload(orderId, OrderShippedPayload.class))
                .isEqualTo(new OrderShippedPayload(orderId, "OO상사", "A-100", 30));
    }

    @Test
    void 확정_전_주문을_출고하면_409_INVALID_ORDER_STATE_이고_발행하지_않는다() {
        // given
        long orderId = save(OrderStatus.PENDING);

        // when
        ResponseEntity<ErrorResponse> res =
                post(orderId, "ship", newKey(), null, ErrorResponse.class);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(409);
        assertThat(res.getBody().code()).isEqualTo("INVALID_ORDER_STATE");
        assertThat(res.getBody().details())
                .containsEntry("currentStatus", "PENDING")
                .containsEntry("action", "SHIP");
        assertThat(outboxTypes(orderId)).isEmpty();
    }

    // ---- 취소 ----

    @Test
    void 확정된_주문을_취소하면_직전_상태와_함께_OrderCancelled_OPERATOR를_발행한다() {
        // given
        long orderId = save(OrderStatus.CONFIRMED);

        // when
        ResponseEntity<OrderCancelResponse> res =
                post(
                        orderId,
                        "cancel",
                        newKey(),
                        Map.of("memo", "거래처 요청"),
                        OrderCancelResponse.class);

        // then: 프로젝터가 reason 으로 CANCELLED·TIMEOUT 을 구분하므로 OPERATOR 여야 함
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        assertThat(res.getBody())
                .isEqualTo(
                        new OrderCancelResponse(
                                orderId, OrderStatus.CANCELLED, OrderStatus.CONFIRMED));
        assertThat(outboxPayload(orderId, OrderCancelledPayload.class))
                .isEqualTo(
                        new OrderCancelledPayload(
                                orderId,
                                "OO상사",
                                "A-100",
                                30,
                                OrderStatus.CONFIRMED,
                                CancelReason.OPERATOR));
    }

    @Test
    void 대기_중이거나_보류된_주문도_본문_없이_취소할_수_있다() {
        for (OrderStatus before : List.of(OrderStatus.PENDING, OrderStatus.STOCK_SHORT)) {
            // given
            long orderId = save(before);

            // when
            ResponseEntity<OrderCancelResponse> res =
                    post(orderId, "cancel", newKey(), null, OrderCancelResponse.class);

            // then
            assertThat(res.getStatusCode().value()).isEqualTo(200);
            assertThat(res.getBody().previousStatus()).isEqualTo(before);
            assertThat(status(orderId)).isEqualTo(OrderStatus.CANCELLED);
        }
    }

    @Test
    void 출고된_주문을_취소하면_409_INVALID_ORDER_STATE() {
        // given
        long orderId = save(OrderStatus.SHIPPED);

        // when
        ResponseEntity<ErrorResponse> res =
                post(orderId, "cancel", newKey(), null, ErrorResponse.class);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(409);
        assertThat(res.getBody().code()).isEqualTo("INVALID_ORDER_STATE");
        assertThat(status(orderId)).isEqualTo(OrderStatus.SHIPPED);
    }

    @Test
    void 메모가_200자를_넘으면_400_VALIDATION_FAILED() {
        // given
        long orderId = save(OrderStatus.CONFIRMED);

        // when
        ResponseEntity<ErrorResponse> res =
                post(
                        orderId,
                        "cancel",
                        newKey(),
                        Map.of("memo", "가".repeat(201)),
                        ErrorResponse.class);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(400);
        assertThat(res.getBody().code()).isEqualTo("VALIDATION_FAILED");
        assertThat(status(orderId)).isEqualTo(OrderStatus.CONFIRMED);
    }

    // ---- 재처리 ----

    @Test
    void 보류된_주문을_재처리하면_202_PENDING_이고_재처리_횟수와_함께_OrderRetryRequested를_발행한다() {
        // given
        long orderId = save(OrderStatus.STOCK_SHORT);

        // when
        ResponseEntity<OrderRetryResponse> res =
                post(orderId, "retry", newKey(), null, OrderRetryResponse.class);

        // then: 보류 사유는 지우고 타임아웃 계산을 다시 시작
        assertThat(res.getStatusCode().value()).isEqualTo(202);
        assertThat(res.getBody())
                .isEqualTo(new OrderRetryResponse(orderId, OrderStatus.PENDING, 1));
        Order order = orders.findById(orderId).orElseThrow();
        assertThat(order.getShortReason()).isNull();
        assertThat(order.getPendingSince()).isAfter(AT);
        assertThat(outboxPayload(orderId, OrderRetryRequestedPayload.class))
                .isEqualTo(new OrderRetryRequestedPayload(orderId, "A-100", 30, 1));
    }

    @Test
    void 보류가_아닌_주문을_재처리하면_409_INVALID_ORDER_STATE() {
        // given
        long orderId = save(OrderStatus.CONFIRMED);

        // when
        ResponseEntity<ErrorResponse> res =
                post(orderId, "retry", newKey(), null, ErrorResponse.class);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(409);
        assertThat(res.getBody().code()).isEqualTo("INVALID_ORDER_STATE");
    }

    // ---- 공통 ----

    @Test
    void 없는_주문이면_404_ORDER_NOT_FOUND() {
        // when
        ResponseEntity<ErrorResponse> res =
                post(999_999L, "ship", newKey(), null, ErrorResponse.class);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(404);
        assertThat(res.getBody().code()).isEqualTo("ORDER_NOT_FOUND");
    }

    @Test
    void 운영자_헤더가_없으면_401_UNAUTHENTICATED_이고_상태는_그대로다() {
        // given
        long orderId = save(OrderStatus.CONFIRMED);
        HttpHeaders headers = new HttpHeaders();
        headers.set(IdempotencyExecutor.HEADER, newKey());

        // when
        ResponseEntity<ErrorResponse> res =
                rest.postForEntity(
                        "/orders/{id}/ship",
                        new HttpEntity<>(null, headers),
                        ErrorResponse.class,
                        orderId);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(401);
        assertThat(res.getBody().code()).isEqualTo("UNAUTHENTICATED");
        assertThat(status(orderId)).isEqualTo(OrderStatus.CONFIRMED);
    }

    @Test
    void 같은_키로_두_번_출고하면_한_번만_처리하고_같은_응답을_돌려준다() {
        // given
        long orderId = save(OrderStatus.CONFIRMED);
        String key = newKey();

        // when: 두 번째는 이미 SHIPPED 지만 409 가 아니라 저장된 200 응답
        ResponseEntity<OrderShipResponse> first =
                post(orderId, "ship", key, null, OrderShipResponse.class);
        ResponseEntity<OrderShipResponse> second =
                post(orderId, "ship", key, null, OrderShipResponse.class);

        // then
        assertThat(second.getStatusCode().value()).isEqualTo(200);
        assertThat(second.getBody()).isEqualTo(first.getBody());
        assertThat(second.getHeaders().getFirst(IdempotencyExecutor.REPLAYED_HEADER))
                .isEqualTo("true");
        assertThat(outboxTypes(orderId)).containsExactly(EventTypes.ORDER_SHIPPED);
    }

    // ---- 동시성 (docs/07 3장) ----

    @Test
    void 같은_주문에_출고와_취소가_동시에_오면_하나만_성공한다() throws Exception {
        // given
        long orderId = save(OrderStatus.CONFIRMED);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);

        // when: 먼저 잠근 쪽이 처리하고, 나머지는 잠금을 기다린 뒤 바뀐 상태를 보고 409
        try {
            Future<Integer> ship =
                    pool.submit(
                            () -> {
                                start.await();
                                return post(orderId, "ship", newKey(), null, String.class)
                                        .getStatusCode()
                                        .value();
                            });
            Future<Integer> cancel =
                    pool.submit(
                            () -> {
                                start.await();
                                return post(orderId, "cancel", newKey(), null, String.class)
                                        .getStatusCode()
                                        .value();
                            });
            start.countDown();

            // then
            assertThat(List.of(ship.get(10, TimeUnit.SECONDS), cancel.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(status(orderId)).isIn(OrderStatus.SHIPPED, OrderStatus.CANCELLED);
        assertThat(outboxTypes(orderId)).hasSize(1);
    }

    @Test
    void 다른_작업이_주문을_3초_넘게_잡고_있으면_409_ORDER_BUSY_이고_같은_키로_다시_보내면_처리된다() throws Exception {
        // given: 다른 트랜잭션이 주문을 잠그고 놓지 않음
        long orderId = save(OrderStatus.CONFIRMED);
        String key = newKey();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder =
                CompletableFuture.runAsync(
                        () ->
                                tx.executeWithoutResult(
                                        status -> {
                                            jdbc.queryForObject(
                                                    "SELECT order_id FROM orders WHERE order_id = ?"
                                                            + " FOR UPDATE",
                                                    Long.class,
                                                    orderId);
                                            locked.countDown();
                                            await(release);
                                        }));
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

        // when
        ResponseEntity<ErrorResponse> busy;
        try {
            busy = post(orderId, "ship", key, null, ErrorResponse.class);
        } finally {
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        }

        // then: 아무것도 반영되지 않았고 멱등성 기록도 없으므로, 같은 키로 다시 보내면 처리됨
        assertThat(busy.getStatusCode().value()).isEqualTo(409);
        assertThat(busy.getBody().code()).isEqualTo("ORDER_BUSY");
        assertThat(busy.getBody().details()).containsEntry("orderId", (int) orderId);
        assertThat(outboxTypes(orderId)).isEmpty();

        ResponseEntity<OrderShipResponse> again =
                post(orderId, "ship", key, null, OrderShipResponse.class);
        assertThat(again.getStatusCode().value()).isEqualTo(200);
        assertThat(again.getHeaders().getFirst(IdempotencyExecutor.REPLAYED_HEADER)).isNull();
        assertThat(status(orderId)).isEqualTo(OrderStatus.SHIPPED);
    }

    // ---- 도우미 ----

    /** 실제 전이 메서드를 거쳐 원하는 상태의 주문을 저장 */
    private long save(OrderStatus target) {
        Order order =
                Order.create(customer, "A-100", "무선 바코드 스캐너", 30, OrderChannel.MANUAL, 1L, AT);
        switch (target) {
            case PENDING -> {}
            case CONFIRMED -> order.confirm(AT);
            case STOCK_SHORT -> order.markStockShort(StockShortReason.INSUFFICIENT, AT);
            case SHIPPED -> {
                order.confirm(AT);
                order.ship(AT);
            }
            default -> throw new IllegalArgumentException(target.name());
        }
        return orders.save(order).getOrderId();
    }

    private <T> ResponseEntity<T> post(
            long orderId, String action, String key, Object body, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(OperatorContext.HEADER, "1");
        headers.set(IdempotencyExecutor.HEADER, key);
        return rest.postForEntity(
                "/orders/{id}/" + action, new HttpEntity<>(body, headers), type, orderId);
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private OrderStatus status(long orderId) {
        return orders.findById(orderId).orElseThrow().getStatus();
    }

    private List<String> outboxTypes(long orderId) {
        return jdbc.queryForList(
                "SELECT event_type FROM outbox WHERE message_key = ? ORDER BY id",
                String.class,
                String.valueOf(orderId));
    }

    private <T> T outboxPayload(long orderId, Class<T> type) {
        String json =
                jdbc.queryForObject(
                        "SELECT payload::text FROM outbox WHERE message_key = ? ORDER BY id LIMIT"
                                + " 1",
                        String.class,
                        String.valueOf(orderId));
        return envelopeReader.payload(envelopeReader.read(json), type);
    }
}
