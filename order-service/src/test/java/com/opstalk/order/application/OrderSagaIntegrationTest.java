package com.opstalk.order.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.EventFixtures;
import com.opstalk.common.event.EventTypes;
import com.opstalk.common.event.Snapshot;
import com.opstalk.common.event.Topics;
import com.opstalk.common.event.payload.OrderConfirmedPayload;
import com.opstalk.common.event.payload.OrderStockShortPayload;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.event.type.StockShortReason;
import com.opstalk.order.KafkaTestContainer;
import com.opstalk.order.PostgresTestContainer;
import com.opstalk.order.domain.Customer;
import com.opstalk.order.domain.Order;
import com.opstalk.order.domain.OrderFixtures;
import com.opstalk.order.infra.CustomerRepository;
import com.opstalk.order.infra.OrderRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 재고 예약 결과 수신 (docs/05 1·2장). 11 완료 기준: PENDING → CONFIRMED / PENDING → STOCK_SHORT / CANCELLED 에
 * StockReserved → 변화 없음 / 같은 이벤트 두 번 → 이벤트 1개만 발행
 *
 * <p>재고 이벤트는 EventFixtures 로 만든 가짜입니다 (docs/13 7장).
 */
@SpringBootTest
@Import({PostgresTestContainer.class, KafkaTestContainer.class})
@ActiveProfiles("test")
class OrderSagaIntegrationTest {

    static final Snapshot AFTER_RESERVE = new Snapshot(100, 30, 70, 2);

    @Autowired OrderSagaService orderSagaService;
    @Autowired OrderRepository orders;
    @Autowired CustomerRepository customers;
    @Autowired JdbcTemplate jdbc;
    @Autowired EnvelopeReader envelopeReader;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired MeterRegistry meterRegistry;

    Customer customer; // OO상사 (V2 시드)

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM orders");
        jdbc.update("DELETE FROM processed_events");
        jdbc.update("DELETE FROM outbox");
        customer =
                customers.findAll().stream()
                        .filter(c -> c.getName().equals("OO상사"))
                        .findFirst()
                        .orElseThrow();
    }

    // ---- 완료 기준 (docs/12 11) ----

    @Test
    void StockReserved를_받으면_확정하고_OrderConfirmed를_발행한다() {
        // given
        long orderId = savePending();

        // when
        orderSagaService.onStockReserved(reserved(orderId));

        // then
        assertThat(status(orderId)).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(outboxTypes(orderId)).containsExactly(EventTypes.ORDER_CONFIRMED);
        assertThat(outboxPayload(orderId, OrderConfirmedPayload.class))
                .isEqualTo(new OrderConfirmedPayload(orderId, "OO상사", "A-100", 30));
    }

    @Test
    void 재고_부족으로_실패하면_보류하고_가용_수량과_함께_OrderStockShort를_발행한다() {
        // given
        long orderId = savePending();

        // when
        orderSagaService.onStockReserveFailed(
                EventFixtures.stockReserveFailed(
                        orderId, "A-100", 30, StockShortReason.INSUFFICIENT, 3));

        // then
        Order order = orders.findById(orderId).orElseThrow();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.STOCK_SHORT);
        assertThat(order.getShortReason()).isEqualTo(StockShortReason.INSUFFICIENT);
        assertThat(outboxPayload(orderId, OrderStockShortPayload.class))
                .isEqualTo(
                        new OrderStockShortPayload(
                                orderId, "OO상사", "A-100", 30, StockShortReason.INSUFFICIENT, 3));
    }

    @Test
    void 없는_품목이면_UNKNOWN_SKU로_보류하고_가용_수량은_비운다() {
        // given
        long orderId = savePending();

        // when
        orderSagaService.onStockReserveFailed(
                EventFixtures.stockReserveFailed(
                        orderId, "A-100", 30, StockShortReason.UNKNOWN_SKU, null));

        // then
        assertThat(orders.findById(orderId).orElseThrow().getShortReason())
                .isEqualTo(StockShortReason.UNKNOWN_SKU);
        assertThat(outboxPayload(orderId, OrderStockShortPayload.class).availableAtCheck())
                .isNull();
    }

    @Test
    void 취소된_주문에_StockReserved가_늦게_오면_상태는_그대로이고_발행하지_않는다() {
        // given
        Order order = OrderFixtures.pending(customer);
        order.cancel(OrderFixtures.CREATED_AT);
        long orderId = orders.save(order).getOrderId();

        // when
        orderSagaService.onStockReserved(reserved(orderId));

        // then: 수신 기록만 남음 (재전달돼도 다시 처리하지 않음)
        assertThat(status(orderId)).isEqualTo(OrderStatus.CANCELLED);
        assertThat(outboxTypes(orderId)).isEmpty();
        assertThat(processedCount()).isEqualTo(1);
    }

    @Test
    void 타임아웃된_주문에_예약_실패가_늦게_오면_상태는_그대로다() {
        // given
        Order order = OrderFixtures.pending(customer);
        order.timeout(OrderFixtures.CREATED_AT);
        long orderId = orders.save(order).getOrderId();

        // when
        orderSagaService.onStockReserveFailed(
                EventFixtures.stockReserveFailed(
                        orderId, "A-100", 30, StockShortReason.INSUFFICIENT, 3));

        // then
        assertThat(status(orderId)).isEqualTo(OrderStatus.TIMEOUT);
        assertThat(outboxTypes(orderId)).isEmpty();
    }

    @Test
    void 같은_이벤트를_두_번_받으면_이벤트는_1개만_발행한다() {
        // given
        long orderId = savePending();
        EventEnvelope event = reserved(orderId);

        // when
        orderSagaService.onStockReserved(event);
        orderSagaService.onStockReserved(EventFixtures.duplicateOf(event));

        // then
        assertThat(outboxTypes(orderId)).containsExactly(EventTypes.ORDER_CONFIRMED);
        assertThat(processedCount()).isEqualTo(1);
    }

    // ---- Saga 시간 지표 (33b) ----

    @Test
    void 확정되면_PENDING_부터_걸린_시간을_confirmed_로_한_번_기록한다() {
        // given
        long orderId = savePending();
        long before = sagaCount("confirmed");

        // when
        orderSagaService.onStockReserved(reserved(orderId));

        // then: 픽스처의 pendingSince(과거 고정 시각)부터 지금까지
        Timer timer = sagaTimer("confirmed");
        assertThat(timer.count()).isEqualTo(before + 1);
        assertThat(timer.max(TimeUnit.SECONDS)).isPositive();
    }

    @Test
    void 보류되면_stock_short_로_기록한다() {
        // given
        long orderId = savePending();
        long before = sagaCount("stock_short");

        // when
        orderSagaService.onStockReserveFailed(
                EventFixtures.stockReserveFailed(
                        orderId, "A-100", 30, StockShortReason.INSUFFICIENT, 3));

        // then
        assertThat(sagaCount("stock_short")).isEqualTo(before + 1);
    }

    @Test
    void 늦게_온_결과나_롤백된_처리는_기록하지_않는다() {
        // given
        Order cancelled = OrderFixtures.pending(customer);
        cancelled.cancel(OrderFixtures.CREATED_AT);
        long cancelledId = orders.save(cancelled).getOrderId();
        long before = sagaCount("confirmed");

        // when: 취소된 주문에 늦게 온 결과, 없는 주문(예외 → 롤백)
        orderSagaService.onStockReserved(reserved(cancelledId));
        assertThatThrownBy(() -> orderSagaService.onStockReserved(reserved(999_998L)))
                .isInstanceOf(IllegalStateException.class);

        // then
        assertThat(sagaCount("confirmed")).isEqualTo(before);
    }

    // ---- 예외 ----

    @Test
    void 없는_주문의_결과면_예외로_롤백해_수신_기록도_남기지_않는다() {
        // when·then: 공통 오류 처리기가 다시 시도할 수 있도록 기록이 남지 않아야 함
        assertThatThrownBy(() -> orderSagaService.onStockReserved(reserved(999_999L)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(processedCount()).isZero();
    }

    // ---- Kafka 연결 ----

    @Test
    void stock_events로_온_StockReserved를_받아_확정하고_OrderConfirmed를_발행한다() {
        // given
        long orderId = savePending();
        EventEnvelope event = reserved(orderId);

        // when
        kafka.send(Topics.STOCK_EVENTS, EventFixtures.key(event), EventFixtures.toJson(event));

        // then: 리스너가 확정하고, 릴레이가 결과를 발행
        await().atMost(Duration.ofSeconds(60))
                .ignoreExceptions()
                .untilAsserted(
                        () -> {
                            assertThat(status(orderId)).isEqualTo(OrderStatus.CONFIRMED);
                            assertThat(
                                            jdbc.queryForObject(
                                                    """
                                                    SELECT count(*) FROM outbox
                                                    WHERE event_type = ? AND message_key = ?
                                                      AND published_at IS NOT NULL
                                                    """,
                                                    Integer.class,
                                                    EventTypes.ORDER_CONFIRMED,
                                                    String.valueOf(orderId)))
                                    .isEqualTo(1);
                        });
    }

    // ---- 도우미 ----

    private Timer sagaTimer(String result) {
        return meterRegistry.get("opstalk.order.saga").tag("result", result).timer();
    }

    private long sagaCount(String result) {
        return sagaTimer(result).count();
    }

    private long savePending() {
        return orders.save(OrderFixtures.pending(customer)).getOrderId();
    }

    private static EventEnvelope reserved(long orderId) {
        return EventFixtures.stockReserved(orderId, "A-100", 30, AFTER_RESERVE);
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

    private int processedCount() {
        return jdbc.queryForObject("SELECT count(*) FROM processed_events", Integer.class);
    }
}
