package com.opstalk.order.domain;

import static com.opstalk.order.domain.OrderFixtures.CREATED_AT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.opstalk.common.event.type.OrderChannel;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.event.type.StockShortReason;
import com.opstalk.common.web.ErrorCode;
import com.opstalk.order.domain.exception.InvalidStateTransitionException;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** 주문 상태 전이 (docs/03 1장 표 전체). 운영자 요청은 위반 시 예외, 이벤트·스케줄러 전이는 false. */
class OrderTest {

    private static final Instant NOW = CREATED_AT.plusSeconds(60);

    // ---- 등록 ----

    @Test
    void 등록하면_PENDING으로_시작하고_타임아웃_계산을_시작한다() {
        // when
        Order order = OrderFixtures.pending();

        // then
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getPendingSince()).isEqualTo(CREATED_AT);
        assertThat(order.getRetryCount()).isZero();
        assertThat(order.getCustomerName()).isEqualTo("OO상사");
        assertThat(order.getCreatedBy()).isEqualTo(1L);
    }

    @Test
    void 수량이_1보다_작으면_등록할_수_없다() {
        // when & then
        assertThatThrownBy(
                        () ->
                                Order.create(
                                        OrderFixtures.customer(),
                                        "A-100",
                                        "무선 바코드 스캐너",
                                        0,
                                        OrderChannel.EXTERNAL,
                                        null,
                                        CREATED_AT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---- PENDING 에서 ----

    @Test
    void 재고_예약에_성공하면_확정된다() {
        // given
        Order order = OrderFixtures.pending();

        // when
        boolean changed = order.confirm(NOW);

        // then
        assertThat(changed).isTrue();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(order.getUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void 재고_예약에_실패하면_사유와_함께_보류된다() {
        // given
        Order order = OrderFixtures.pending();

        // when
        boolean changed = order.markStockShort(StockShortReason.UNKNOWN_SKU, NOW);

        // then
        assertThat(changed).isTrue();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.STOCK_SHORT);
        assertThat(order.getShortReason()).isEqualTo(StockShortReason.UNKNOWN_SKU);
    }

    @Test
    void 대기_중_10분이_지나면_타임아웃된다() {
        // given
        Order order = OrderFixtures.pending();

        // when
        boolean changed = order.timeout(NOW);

        // then
        assertThat(changed).isTrue();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.TIMEOUT);
    }

    // ---- 재처리 ----

    @Test
    void 보류된_주문을_재처리하면_다시_대기하고_타임아웃_계산을_새로_시작한다() {
        // given
        Order order = OrderFixtures.inStatus(OrderStatus.STOCK_SHORT);

        // when
        order.retry(NOW);

        // then
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getRetryCount()).isEqualTo(1);
        assertThat(order.getShortReason()).isNull();
        assertThat(order.getPendingSince()).isEqualTo(NOW);
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = "STOCK_SHORT", mode = EnumSource.Mode.EXCLUDE)
    void 보류가_아니면_재처리할_수_없다(OrderStatus status) {
        // given
        Order order = OrderFixtures.inStatus(status);

        // when & then
        assertRejected(() -> order.retry(NOW), status, OrderAction.RETRY);
    }

    // ---- 출고 ----

    @Test
    void 확정된_주문은_출고할_수_있다() {
        // given
        Order order = OrderFixtures.inStatus(OrderStatus.CONFIRMED);

        // when
        order.ship(NOW);

        // then
        assertThat(order.getStatus()).isEqualTo(OrderStatus.SHIPPED);
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = "CONFIRMED", mode = EnumSource.Mode.EXCLUDE)
    void 확정된_주문만_출고할_수_있다(OrderStatus status) {
        // given
        Order order = OrderFixtures.inStatus(status);

        // when & then
        assertRejected(() -> order.ship(NOW), status, OrderAction.SHIP);
    }

    // ---- 취소 ----

    @ParameterizedTest
    @EnumSource(
            value = OrderStatus.class,
            names = {"PENDING", "STOCK_SHORT", "CONFIRMED"})
    void 출고_전_주문은_취소할_수_있고_직전_상태를_돌려준다(OrderStatus status) {
        // given
        Order order = OrderFixtures.inStatus(status);

        // when
        OrderStatus previous = order.cancel(NOW);

        // then
        assertThat(previous).isEqualTo(status);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
    }

    @ParameterizedTest
    @EnumSource(
            value = OrderStatus.class,
            names = {"SHIPPED", "CANCELLED", "TIMEOUT"})
    void 출고했거나_끝난_주문은_취소할_수_없다(OrderStatus status) {
        // given
        Order order = OrderFixtures.inStatus(status);

        // when & then
        assertRejected(() -> order.cancel(NOW), status, OrderAction.CANCEL);
    }

    // ---- 늦게·중복으로 온 이벤트, 스케줄러 ----

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = "PENDING", mode = EnumSource.Mode.EXCLUDE)
    void 대기_중이_아니면_예약_결과_이벤트를_무시한다(OrderStatus status) {
        // given: 취소·타임아웃 뒤 늦게 왔거나, 이미 확정된 뒤 중복으로 옴
        Order order = OrderFixtures.inStatus(status);

        // when
        boolean confirmed = order.confirm(NOW);
        boolean markedShort = order.markStockShort(StockShortReason.INSUFFICIENT, NOW);

        // then: 예외 없이 false, 상태 그대로
        assertThat(confirmed).isFalse();
        assertThat(markedShort).isFalse();
        assertThat(order.getStatus()).isEqualTo(status);
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = "PENDING", mode = EnumSource.Mode.EXCLUDE)
    void 스캔한_뒤_상태가_바뀌었으면_타임아웃하지_않는다(OrderStatus status) {
        // given
        Order order = OrderFixtures.inStatus(status);

        // when
        boolean changed = order.timeout(NOW);

        // then
        assertThat(changed).isFalse();
        assertThat(order.getStatus()).isEqualTo(status);
    }

    private static void assertRejected(
            Runnable action, OrderStatus current, OrderAction orderAction) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        InvalidStateTransitionException.class,
                        e -> {
                            assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_ORDER_STATE);
                            assertThat(e.getDetails())
                                    .containsEntry("currentStatus", current)
                                    .containsEntry("action", orderAction);
                        });
    }
}
