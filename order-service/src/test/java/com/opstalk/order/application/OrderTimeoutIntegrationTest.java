package com.opstalk.order.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.EventTypes;
import com.opstalk.common.event.payload.OrderCancelledPayload;
import com.opstalk.common.event.type.CancelReason;
import com.opstalk.common.event.type.OrderChannel;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.event.type.StockShortReason;
import com.opstalk.order.KafkaTestContainer;
import com.opstalk.order.PostgresTestContainer;
import com.opstalk.order.domain.Customer;
import com.opstalk.order.domain.Order;
import com.opstalk.order.infra.CustomerRepository;
import com.opstalk.order.infra.OrderRepository;
import com.opstalk.order.infra.OrderTimeoutScheduler;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 주문 타임아웃 (docs/05 7장). 16 완료 기준 중 주문 쪽: PENDING 10분 → TIMEOUT + OrderCancelled(reason=TIMEOUT).
 *
 * <p>10분을 기다리지 않고 pending_since 를 과거로 만들어 서비스·스케줄러 메서드를 직접 부릅니다 (테스트 프로필은 스케줄러 꺼짐). 재고 쪽 절반(Created
 * → Cancelled 순서로 해제)은 재고 서비스 테스트가, 둘을 합친 S11 은 15 통합 시나리오가 확인합니다.
 */
@SpringBootTest
@Import({PostgresTestContainer.class, KafkaTestContainer.class})
@ActiveProfiles("test")
class OrderTimeoutIntegrationTest {

    @Autowired OrderTimeoutService orderTimeoutService;
    @Autowired OrderRepository orders;
    @Autowired CustomerRepository customers;
    @Autowired JdbcTemplate jdbc;
    @Autowired EnvelopeReader envelopeReader;
    @Autowired TransactionTemplate tx;
    @Autowired Clock clock;
    @Autowired ApplicationContext context;

    Customer customer; // OO상사 (V2 시드)
    Instant now;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM orders");
        jdbc.update("DELETE FROM outbox");
        customer =
                customers.findAll().stream()
                        .filter(c -> c.getName().equals("OO상사"))
                        .findFirst()
                        .orElseThrow();
        now = clock.instant();
    }

    // ---- 완료 기준 (docs/12 16) ----

    @Test
    void PENDING으로_10분이_지나면_TIMEOUT_이고_OrderCancelled_TIMEOUT을_발행한다() {
        // given
        long orderId = pendingSince(minutesAgo(11));

        // when
        boolean timedOut = orderTimeoutService.timeout(orderId);

        // then: 프로젝터가 reason 으로 TIMEOUT 을 구분, 시스템 처리라 operatorId 없음
        assertThat(timedOut).isTrue();
        assertThat(status(orderId)).isEqualTo(OrderStatus.TIMEOUT);
        EventEnvelope event = outboxEvent(orderId);
        assertThat(event.eventType()).isEqualTo(EventTypes.ORDER_CANCELLED);
        assertThat(event.operatorId()).isNull();
        assertThat(envelopeReader.payload(event, OrderCancelledPayload.class))
                .isEqualTo(
                        new OrderCancelledPayload(
                                orderId,
                                "OO상사",
                                "A-100",
                                30,
                                OrderStatus.PENDING,
                                CancelReason.TIMEOUT));
    }

    @Test
    void 후보는_10분이_지난_PENDING_주문만이다() {
        // given
        long expired = pendingSince(minutesAgo(11));
        pendingSince(minutesAgo(9)); // 아직 아님
        save(minutesAgo(30), OrderStatus.CONFIRMED); // 오래됐지만 PENDING 아님
        save(minutesAgo(30), OrderStatus.STOCK_SHORT);

        // when·then
        assertThat(orderTimeoutService.findCandidates()).containsExactly(expired);
    }

    @Test
    void 재처리한_주문은_재처리_시각부터_다시_센다() {
        // given: 30분 전 등록 → 보류 → 2분 전 재처리
        Order order = create(minutesAgo(30));
        order.markStockShort(StockShortReason.INSUFFICIENT, minutesAgo(29));
        order.retry(minutesAgo(2));
        long orderId = orders.save(order).getOrderId();

        // when·then
        assertThat(orderTimeoutService.findCandidates()).doesNotContain(orderId);
    }

    // ---- 경합 ----

    @Test
    void 후보로_잡힌_뒤_확정된_주문은_그대로_두고_발행하지_않는다() {
        // given: 스캔 후 처리 전에 StockReserved 가 먼저 반영됨
        long orderId = pendingSince(minutesAgo(11));
        assertThat(orderTimeoutService.findCandidates()).contains(orderId);
        Order order = orders.findById(orderId).orElseThrow();
        order.confirm(now);
        orders.save(order);

        // when
        boolean timedOut = orderTimeoutService.timeout(orderId);

        // then
        assertThat(timedOut).isFalse();
        assertThat(status(orderId)).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(outboxCount(orderId)).isZero();
    }

    @Test
    void 같은_주문을_두_번_처리해도_이벤트는_1건이다() {
        // given: 서버 두 대가 같은 후보를 잡은 상황
        long orderId = pendingSince(minutesAgo(11));

        // when
        boolean first = orderTimeoutService.timeout(orderId);
        boolean second = orderTimeoutService.timeout(orderId);

        // then
        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(outboxCount(orderId)).isEqualTo(1);
    }

    @Test
    void 잠금을_못_잡은_주문만_건너뛰고_나머지는_처리한다() throws Exception {
        // given: 세 건 중 한 건을 다른 트랜잭션이 잡고 놓지 않음
        long locked = pendingSince(minutesAgo(13));
        long second = pendingSince(minutesAgo(12));
        long third = pendingSince(minutesAgo(11));
        CountDownLatch acquired = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder =
                CompletableFuture.runAsync(
                        () ->
                                tx.executeWithoutResult(
                                        s -> {
                                            jdbc.queryForObject(
                                                    "SELECT order_id FROM orders WHERE order_id = ?"
                                                            + " FOR UPDATE",
                                                    Long.class,
                                                    locked);
                                            acquired.countDown();
                                            await(release);
                                        }));
        assertThat(acquired.await(10, TimeUnit.SECONDS)).isTrue();

        // when: 잠긴 건은 3초 대기 후 실패 → 로그만 남기고 다음 건
        try {
            new OrderTimeoutScheduler(orderTimeoutService).run();
        } finally {
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        }

        // then: 실패한 건은 PENDING 그대로라 다음 주기에 다시 후보
        assertThat(List.of(status(second), status(third))).containsOnly(OrderStatus.TIMEOUT);
        assertThat(status(locked)).isEqualTo(OrderStatus.PENDING);
        assertThat(orderTimeoutService.findCandidates()).containsExactly(locked);
    }

    @Test
    void 테스트_프로필에서는_스케줄러가_등록되지_않는다() {
        assertThat(context.getBeansOfType(OrderTimeoutScheduler.class)).isEmpty();
    }

    // ---- 도우미 ----

    private Instant minutesAgo(int minutes) {
        return now.minus(Duration.ofMinutes(minutes));
    }

    private Order create(Instant at) {
        return Order.create(customer, "A-100", "무선 바코드 스캐너", 30, OrderChannel.MANUAL, 1L, at);
    }

    private long pendingSince(Instant at) {
        return orders.save(create(at)).getOrderId();
    }

    private long save(Instant at, OrderStatus target) {
        Order order = create(at);
        switch (target) {
            case CONFIRMED -> order.confirm(at);
            case STOCK_SHORT -> order.markStockShort(StockShortReason.INSUFFICIENT, at);
            default -> throw new IllegalArgumentException(target.name());
        }
        return orders.save(order).getOrderId();
    }

    private OrderStatus status(long orderId) {
        return orders.findById(orderId).orElseThrow().getStatus();
    }

    private int outboxCount(long orderId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM outbox WHERE message_key = ?",
                Integer.class,
                String.valueOf(orderId));
    }

    private EventEnvelope outboxEvent(long orderId) {
        return envelopeReader.read(
                jdbc.queryForObject(
                        "SELECT payload::text FROM outbox WHERE message_key = ? ORDER BY id LIMIT"
                                + " 1",
                        String.class,
                        String.valueOf(orderId)));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
