package com.opstalk.stock.application;

import static com.opstalk.common.event.EventFixtures.duplicateOf;
import static com.opstalk.common.event.EventFixtures.orderCancelled;
import static com.opstalk.common.event.EventFixtures.orderCreated;
import static com.opstalk.common.event.EventFixtures.orderRetryRequested;
import static com.opstalk.common.event.EventFixtures.orderShipped;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.EventFixtures;
import com.opstalk.common.event.EventTypes;
import com.opstalk.common.event.Topics;
import com.opstalk.common.event.type.CancelReason;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.stock.KafkaTestContainer;
import com.opstalk.stock.PostgresTestContainer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 재고 측 Saga (docs/03 2장, docs/07 4장). 13 완료 기준 + 늦게·중복으로 온 이벤트.
 *
 * <p>주문 이벤트는 EventFixtures 로 만든 가짜입니다 (docs/13 7장). 매 테스트 뒤에 "stock.reserved = RESERVED 예약 수량 합" 을
 * 확인합니다.
 */
@SpringBootTest
@Import({PostgresTestContainer.class, KafkaTestContainer.class})
@ActiveProfiles("test")
class ReservationSagaIntegrationTest {

    static final String SKU = "A-100";

    @Autowired ReservationService reservationService;
    @Autowired JdbcTemplate jdbc;
    @Autowired KafkaTemplate<String, String> kafka;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM stock_reservation");
        jdbc.update("DELETE FROM processed_events");
        jdbc.update("DELETE FROM outbox");
        jdbc.update("UPDATE stock SET on_hand = 0, reserved = 0, version = 0");
    }

    @AfterEach
    void 예약_합계가_재고의_예약_수량과_같다() {
        Integer mismatches =
                jdbc.queryForObject(
                        """
                        SELECT count(*) FROM stock s
                        WHERE s.reserved <> (SELECT coalesce(sum(r.quantity), 0)
                                             FROM stock_reservation r
                                             WHERE r.sku = s.sku AND r.status = 'RESERVED')
                        """,
                        Integer.class);
        assertThat(mismatches).isZero();
    }

    // ---- 완료 기준 (docs/12 13) ----

    @Test
    void 재고가_충분하면_예약하고_StockReserved를_발행한다() {
        // given
        onHand(SKU, 100);

        // when
        reservationService.reserve(orderCreated(1, SKU, 30));

        // then
        assertThat(reservationStatus(1)).isEqualTo("RESERVED");
        assertThat(stock(SKU)).containsEntry("on_hand", 100).containsEntry("reserved", 30);
        assertThat(outboxTypes()).containsExactly(EventTypes.STOCK_RESERVED);
        assertThat(outboxPayload(EventTypes.STOCK_RESERVED))
                .contains("\"quantity\": 30")
                .contains("\"available\": 70");
    }

    @Test
    void 재고가_부족하면_StockReserveFailed를_발행하고_수량은_그대로다() {
        // given
        onHand(SKU, 5);

        // when
        reservationService.reserve(orderCreated(1, SKU, 30));

        // then
        assertThat(reservationCount()).isZero();
        assertThat(stock(SKU)).containsEntry("reserved", 0).containsEntry("version", 1L);
        assertThat(outboxTypes()).containsExactly(EventTypes.STOCK_RESERVE_FAILED);
        assertThat(outboxPayload(EventTypes.STOCK_RESERVE_FAILED))
                .contains("\"reason\": \"INSUFFICIENT\"")
                .contains("\"available\": 5");
    }

    @Test
    void 가용_10에_8개_주문_2건이_동시에_와도_1건만_예약된다() throws Exception {
        // given
        onHand(SKU, 10);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);

        // when
        try {
            List<Future<?>> results =
                    List.of(1L, 2L).stream()
                            .<Future<?>>map(
                                    orderId ->
                                            pool.submit(
                                                    () -> {
                                                        start.await();
                                                        reservationService.reserve(
                                                                orderCreated(orderId, SKU, 8));
                                                        return null;
                                                    }))
                            .toList();
            start.countDown();
            for (Future<?> f : results) {
                f.get();
            }
        } finally {
            pool.shutdown();
        }

        // then: 초과 예약 없음 (docs/13 S2)
        assertThat(reservationCount()).isEqualTo(1);
        assertThat(stock(SKU)).containsEntry("reserved", 8);
        assertThat(outboxTypes())
                .containsExactlyInAnyOrder(
                        EventTypes.STOCK_RESERVED, EventTypes.STOCK_RESERVE_FAILED);
    }

    @Test
    void 확정_주문을_취소하면_예약을_풀고_StockReleased를_발행한다() {
        // given
        onHand(SKU, 100);
        reservationService.reserve(orderCreated(1, SKU, 30));

        // when
        reservationService.release(cancelled(1, 30, OrderStatus.CONFIRMED));

        // then
        assertThat(reservationStatus(1)).isEqualTo("RELEASED");
        assertThat(stock(SKU)).containsEntry("on_hand", 100).containsEntry("reserved", 0);
        assertThat(outboxTypes())
                .containsExactly(EventTypes.STOCK_RESERVED, EventTypes.STOCK_RELEASED);
    }

    @Test
    void 취소가_먼저_오면_방어행을_남기고_늦게_온_예약은_무시한다() {
        // given
        onHand(SKU, 100);

        // when: 예약 전에 취소 도착 → 뒤늦게 OrderCreated (docs/13 S5)
        reservationService.release(cancelled(1, 30, OrderStatus.PENDING));
        reservationService.reserve(orderCreated(1, SKU, 30));

        // then
        assertThat(reservationStatus(1)).isEqualTo("RELEASED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT quantity FROM stock_reservation WHERE order_id = 1",
                                Integer.class))
                .isZero();
        assertThat(stock(SKU)).containsEntry("reserved", 0);
        assertThat(outboxTypes()).isEmpty();
    }

    @Test
    void 출고하면_실재고와_예약을_함께_줄이고_StockShipped를_발행한다() {
        // given
        onHand(SKU, 100);
        reservationService.reserve(orderCreated(1, SKU, 30));

        // when
        reservationService.ship(orderShipped(1, SKU, 30));

        // then
        assertThat(reservationStatus(1)).isEqualTo("SHIPPED");
        assertThat(stock(SKU)).containsEntry("on_hand", 70).containsEntry("reserved", 0);
        assertThat(outboxTypes())
                .containsExactly(EventTypes.STOCK_RESERVED, EventTypes.STOCK_SHIPPED);
    }

    // ---- 경계 상황 ----

    @Test
    void 없는_품목이면_UNKNOWN_SKU로_실패한다() {
        // when
        reservationService.reserve(orderCreated(1, "NOPE-1", 1));

        // then
        assertThat(reservationCount()).isZero();
        assertThat(outboxPayload(EventTypes.STOCK_RESERVE_FAILED))
                .contains("\"reason\": \"UNKNOWN_SKU\"");
    }

    @Test
    void 같은_이벤트가_다시_와도_한_번만_예약한다() {
        // given
        onHand(SKU, 100);
        EventEnvelope created = orderCreated(1, SKU, 30);

        // when
        reservationService.reserve(created);
        reservationService.reserve(duplicateOf(created));

        // then
        assertThat(stock(SKU)).containsEntry("reserved", 30);
        assertThat(outboxTypes()).containsExactly(EventTypes.STOCK_RESERVED);
    }

    @Test
    void 이미_예약된_주문의_재처리_요청은_결과만_다시_알린다() {
        // given
        onHand(SKU, 100);
        reservationService.reserve(orderCreated(1, SKU, 30));

        // when: 다른 eventId 로 같은 주문 예약 요청
        reservationService.reserve(orderRetryRequested(1, SKU, 30, 1));

        // then: 수량은 한 번만, 결과 이벤트는 두 번
        assertThat(stock(SKU)).containsEntry("reserved", 30);
        assertThat(outboxTypes())
                .containsExactly(EventTypes.STOCK_RESERVED, EventTypes.STOCK_RESERVED);
    }

    @Test
    void 보류된_주문의_재처리_요청은_다시_예약을_시도한다() {
        // given: 처음엔 부족 → 입고 후 재처리
        onHand(SKU, 5);
        reservationService.reserve(orderCreated(1, SKU, 30));
        onHand(SKU, 100);

        // when
        reservationService.reserve(orderRetryRequested(1, SKU, 30, 1));

        // then
        assertThat(reservationStatus(1)).isEqualTo("RESERVED");
        assertThat(outboxTypes())
                .containsExactly(EventTypes.STOCK_RESERVE_FAILED, EventTypes.STOCK_RESERVED);
    }

    @Test
    void 없는_품목_주문의_취소는_방어행_없이_끝난다() {
        // when
        reservationService.release(
                orderCancelled(1, "NOPE-1", 1, OrderStatus.STOCK_SHORT, CancelReason.OPERATOR));

        // then
        assertThat(reservationCount()).isZero();
        assertThat(outboxTypes()).isEmpty();
    }

    @Test
    void 이미_해제된_예약을_다시_취소해도_수량은_그대로다() {
        // given
        onHand(SKU, 100);
        reservationService.reserve(orderCreated(1, SKU, 30));
        reservationService.release(cancelled(1, 30, OrderStatus.CONFIRMED));

        // when: 다른 eventId 의 취소
        reservationService.release(cancelled(1, 30, OrderStatus.CONFIRMED));

        // then
        assertThat(stock(SKU)).containsEntry("reserved", 0).containsEntry("on_hand", 100);
        assertThat(outboxTypes())
                .containsExactly(EventTypes.STOCK_RESERVED, EventTypes.STOCK_RELEASED);
    }

    @Test
    void 예약_없이_출고가_오면_예외로_알리고_수량은_그대로다() {
        // given
        onHand(SKU, 100);

        // when & then: 트랜잭션 롤백 → Inbox 기록도 사라져 재시도 가능
        assertThatThrownBy(() -> reservationService.ship(orderShipped(1, SKU, 30)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(stock(SKU)).containsEntry("on_hand", 100);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_events", Integer.class))
                .isZero();
    }

    // ---- Kafka 연결 ----

    @Test
    void order_events로_온_OrderCreated를_받아_StockReserved를_발행한다() {
        // given
        onHand(SKU, 100);
        EventEnvelope created = orderCreated(77, SKU, 30);

        // when
        kafka.send(Topics.ORDER_EVENTS, EventFixtures.key(created), EventFixtures.toJson(created));

        // then: 리스너가 예약하고, 릴레이가 결과를 발행
        await().atMost(Duration.ofSeconds(60))
                .ignoreExceptions()
                .untilAsserted(
                        () -> {
                            assertThat(reservationStatus(77)).isEqualTo("RESERVED");
                            assertThat(
                                            jdbc.queryForObject(
                                                    """
                                                    SELECT count(*) FROM outbox
                                                    WHERE event_type = ? AND message_key = '77'
                                                      AND published_at IS NOT NULL
                                                    """,
                                                    Integer.class,
                                                    EventTypes.STOCK_RESERVED))
                                    .isEqualTo(1);
                        });
    }

    // ---- 도우미 ----

    private static EventEnvelope cancelled(long orderId, int quantity, OrderStatus previous) {
        return orderCancelled(orderId, SKU, quantity, previous, CancelReason.OPERATOR);
    }

    private void onHand(String sku, int quantity) {
        jdbc.update(
                "UPDATE stock SET on_hand = ?, version = version + 1 WHERE sku = ?", quantity, sku);
    }

    private Map<String, Object> stock(String sku) {
        return jdbc.queryForMap("SELECT on_hand, reserved, version FROM stock WHERE sku = ?", sku);
    }

    private String reservationStatus(long orderId) {
        return jdbc.queryForObject(
                "SELECT status FROM stock_reservation WHERE order_id = ?", String.class, orderId);
    }

    private int reservationCount() {
        return jdbc.queryForObject("SELECT count(*) FROM stock_reservation", Integer.class);
    }

    private List<String> outboxTypes() {
        return jdbc.queryForList("SELECT event_type FROM outbox ORDER BY id", String.class);
    }

    private String outboxPayload(String eventType) {
        return jdbc.queryForObject(
                "SELECT payload::text FROM outbox WHERE event_type = ? ORDER BY id LIMIT 1",
                String.class,
                eventType);
    }
}
