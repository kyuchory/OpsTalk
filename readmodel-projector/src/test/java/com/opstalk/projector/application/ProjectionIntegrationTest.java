package com.opstalk.projector.application;

import static com.opstalk.common.event.EventFixtures.duplicateOf;
import static com.opstalk.common.event.EventFixtures.orderCancelled;
import static com.opstalk.common.event.EventFixtures.orderConfirmed;
import static com.opstalk.common.event.EventFixtures.orderCreated;
import static com.opstalk.common.event.EventFixtures.orderRetryRequested;
import static com.opstalk.common.event.EventFixtures.orderShipped;
import static com.opstalk.common.event.EventFixtures.orderStockShort;
import static com.opstalk.common.event.EventFixtures.stockReceived;
import static com.opstalk.common.event.EventFixtures.stockReserveFailed;
import static com.opstalk.common.event.EventFixtures.stockReserved;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.EventFixtures;
import com.opstalk.common.event.Snapshot;
import com.opstalk.common.event.Topics;
import com.opstalk.common.event.type.CancelReason;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.event.type.StockShortReason;
import com.opstalk.projector.TestContainers;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * readModel 반영 규칙 (docs/09 3장). 10 완료 기준 3개 + 경계 상황.
 *
 * <p>이벤트는 EventFixtures 로 만든 가짜입니다. 주문 서비스 없이 개발하기 위해서입니다 (docs/13 7장).
 */
@SpringBootTest
@Import(TestContainers.class)
@ActiveProfiles("test")
class ProjectionIntegrationTest {

    static final String SKU = "A-100";

    @Autowired OrderProjection orderProjection;
    @Autowired StockProjection stockProjection;
    @Autowired JdbcTemplate jdbc;
    @Autowired KafkaTemplate<String, String> kafka;

    @BeforeEach
    void clear() {
        jdbc.update("DELETE FROM order_status");
        jdbc.update("DELETE FROM stock_snapshot");
        jdbc.update("DELETE FROM processed_events");
    }

    // ---- 완료 기준 3개 (docs/12 10) ----

    @Test
    void 주문_이벤트가_순서대로_상태에_반영된다() {
        // given
        long orderId = 1023;

        // when & then: 등록 → 확정 → 출고
        orderProjection.apply(orderCreated(orderId, SKU, 30));
        assertThat(status(orderId)).isEqualTo("PENDING");

        orderProjection.apply(orderConfirmed(orderId, SKU, 30));
        assertThat(status(orderId)).isEqualTo("CONFIRMED");

        orderProjection.apply(orderShipped(orderId, SKU, 30));
        assertThat(status(orderId)).isEqualTo("SHIPPED");
    }

    @Test
    void 재고_snapshot이_역순으로_도착해도_최신_버전을_유지한다() {
        // given: 실제 순서 v3(입고 → 100) → v4(예약 → 가용 70)
        EventEnvelope v3 = stockReceived(5, SKU, 30, Snapshot.of(100, 0, 3));
        EventEnvelope v4 = stockReserved(1023, SKU, 30, Snapshot.of(100, 30, 4));

        // when: v4 가 먼저 도착 (키가 sku 와 orderId 로 달라 파티션이 다를 수 있음)
        boolean v4Applied = stockProjection.apply(v4);
        boolean v3Applied = stockProjection.apply(v3);

        // then: 늦게 온 v3 는 무시되고 v4 값이 남음 (docs/13 S13)
        assertThat(v4Applied).isTrue();
        assertThat(v3Applied).isFalse();
        assertThat(stock(SKU))
                .containsEntry("on_hand", 100)
                .containsEntry("reserved", 30)
                .containsEntry("available", 70)
                .containsEntry("stock_version", 4L);
    }

    @Test
    void 같은_이벤트가_다시_와도_한_번만_반영된다() {
        // given: 보류 → 재처리 요청(PENDING)
        long orderId = 1024;
        EventEnvelope stockShort =
                orderStockShort(orderId, SKU, 30, StockShortReason.INSUFFICIENT, 3);
        orderProjection.apply(orderCreated(orderId, SKU, 30));
        orderProjection.apply(stockShort);
        orderProjection.apply(orderRetryRequested(orderId, SKU, 30, 1));

        // when: 앞의 보류 이벤트가 (같은 eventId 로) 다시 도착
        boolean applied = orderProjection.apply(duplicateOf(stockShort));

        // then: Inbox 가 막지 않으면 PENDING 이 STOCK_SHORT 로 되돌아감
        assertThat(applied).isFalse();
        assertThat(status(orderId)).isEqualTo("PENDING");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM processed_events WHERE event_id = ?",
                                Integer.class,
                                stockShort.eventId()))
                .isEqualTo(1);
    }

    // ---- 경계 상황 ----

    @Test
    void 보류되면_사유가_남고_재처리_요청이면_지워진다() {
        long orderId = 1025;
        orderProjection.apply(orderCreated(orderId, SKU, 30));

        orderProjection.apply(orderStockShort(orderId, SKU, 30, StockShortReason.INSUFFICIENT, 3));
        assertThat(order(orderId)).containsEntry("short_reason", "INSUFFICIENT");

        orderProjection.apply(orderRetryRequested(orderId, SKU, 30, 1));
        assertThat(order(orderId))
                .containsEntry("status", "PENDING")
                .containsEntry("short_reason", null);
    }

    @Test
    void 타임아웃_취소는_TIMEOUT_운영자_취소는_CANCELLED() {
        orderProjection.apply(orderCreated(1, SKU, 1));
        orderProjection.apply(orderCreated(2, SKU, 1));

        orderProjection.apply(orderCancelled(1, SKU, 1, OrderStatus.PENDING, CancelReason.TIMEOUT));
        orderProjection.apply(
                orderCancelled(2, SKU, 1, OrderStatus.CONFIRMED, CancelReason.OPERATOR));

        assertThat(status(1)).isEqualTo("TIMEOUT");
        assertThat(status(2)).isEqualTo("CANCELLED");
    }

    @Test
    void 주문_등록은_거래처_품목_정보를_함께_남긴다() {
        orderProjection.apply(orderCreated(1026, SKU, 30));

        assertThat(order(1026))
                .containsEntry("customer_name", EventFixtures.CUSTOMER_NAME)
                .containsEntry("customer_grade", "PRIORITY")
                .containsEntry("product_name", EventFixtures.PRODUCT_NAME)
                .containsEntry("quantity", 30);
    }

    @Test
    void 입고_이벤트는_품목명까지_채운다() {
        stockProjection.apply(stockReceived(1, SKU, 20, Snapshot.of(20, 0, 1)));

        assertThat(stock(SKU))
                .containsEntry("product_name", EventFixtures.PRODUCT_NAME)
                .containsEntry("on_hand", 20);
    }

    @Test
    void 품목명이_없는_재고_행은_주문_등록_이벤트가_채운다() {
        // given: 품목명이 없는 예약 이벤트로 먼저 행이 생김
        stockProjection.apply(stockReserved(1027, SKU, 5, Snapshot.of(20, 5, 2)));
        assertThat(stock(SKU)).containsEntry("product_name", null);

        // when
        orderProjection.apply(orderCreated(1027, SKU, 5));

        // then
        assertThat(stock(SKU)).containsEntry("product_name", EventFixtures.PRODUCT_NAME);
    }

    @Test
    void 수치가_없는_예약_실패_이벤트는_재고를_건드리지_않는다() {
        boolean applied =
                stockProjection.apply(
                        stockReserveFailed(1028, SKU, 30, StockShortReason.INSUFFICIENT, 3));

        assertThat(applied).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_snapshot", Integer.class))
                .isZero();
    }

    @Test
    void Kafka로_받은_이벤트가_readModel에_반영된다() {
        // given
        EventEnvelope created = orderCreated(2001, SKU, 7);
        EventEnvelope received = stockReceived(9, SKU, 50, Snapshot.of(50, 0, 1));

        // when: 실제 토픽으로 발행 → 리스너가 소비
        kafka.send(Topics.ORDER_EVENTS, EventFixtures.key(created), EventFixtures.toJson(created));
        kafka.send(
                Topics.STOCK_EVENTS, EventFixtures.key(received), EventFixtures.toJson(received));

        // then: 컨슈머 그룹 참여가 느린 환경(CI)을 고려해 넉넉히. 행이 아직 없을 때의 예외도 기다림
        await().atMost(Duration.ofSeconds(60))
                .ignoreExceptions()
                .untilAsserted(
                        () -> {
                            assertThat(status(2001)).isEqualTo("PENDING");
                            assertThat(stock(SKU)).containsEntry("available", 50);
                        });
    }

    // ---- 도우미 ----

    private String status(long orderId) {
        return jdbc.queryForObject(
                "SELECT status FROM order_status WHERE order_id = ?", String.class, orderId);
    }

    private Map<String, Object> order(long orderId) {
        return jdbc.queryForMap("SELECT * FROM order_status WHERE order_id = ?", orderId);
    }

    private Map<String, Object> stock(String sku) {
        return jdbc.queryForMap("SELECT * FROM stock_snapshot WHERE sku = ?", sku);
    }
}
