package com.opstalk.notification.application;

import static com.opstalk.common.event.EventFixtures.orderCancelled;
import static com.opstalk.common.event.EventFixtures.orderConfirmed;
import static com.opstalk.common.event.EventFixtures.orderCreated;
import static com.opstalk.common.event.EventFixtures.orderRetryRequested;
import static com.opstalk.common.event.EventFixtures.orderShipped;
import static com.opstalk.common.event.EventFixtures.orderStockShort;
import static com.opstalk.common.event.EventFixtures.stockReceived;
import static com.opstalk.common.event.EventFixtures.stockReleased;
import static com.opstalk.common.event.EventFixtures.stockReserveFailed;
import static com.opstalk.common.event.EventFixtures.stockReserved;
import static com.opstalk.common.event.EventFixtures.stockShipped;
import static org.assertj.core.api.Assertions.assertThat;

import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.EventJson;
import com.opstalk.common.event.Snapshot;
import com.opstalk.common.event.type.CancelReason;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.event.type.StockShortReason;
import com.opstalk.notification.domain.NotificationDraft;
import com.opstalk.notification.domain.NotificationLevel;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** 이벤트 → 알림 문구·레벨 (docs/06 5장 표) */
class NotificationMessagesTest {

    final NotificationMessages messages =
            new NotificationMessages(new EnvelopeReader(EventJson.newObjectMapper()));

    @Test
    void 확정() {
        assertThat(render(orderConfirmed(1023, "A-100", 30)))
                .isEqualTo(
                        new NotificationDraft(
                                NotificationLevel.SUCCESS,
                                1023L,
                                "A-100",
                                "OO상사 주문 1023 (A-100 30개) 확정"));
    }

    @Test
    void 재고_부족_보류는_확인_시점_가용_수량을_보여준다() {
        assertThat(render(orderStockShort(1023, "A-100", 30, StockShortReason.INSUFFICIENT, 3)))
                .isEqualTo(
                        new NotificationDraft(
                                NotificationLevel.WARN,
                                1023L,
                                "A-100",
                                "OO상사 주문 1023 재고 부족으로 보류 (가용 3개)"));
    }

    @Test
    void 없는_품목_보류는_가용_수량_대신_품목을_보여준다() {
        assertThat(
                        render(
                                        orderStockShort(
                                                1023,
                                                "Z-999",
                                                30,
                                                StockShortReason.UNKNOWN_SKU,
                                                null))
                                .message())
                .isEqualTo("OO상사 주문 1023 등록되지 않은 품목(Z-999)으로 보류");
    }

    @Test
    void 운영자_취소와_타임아웃_취소는_문구가_다르다() {
        assertThat(
                        render(
                                orderCancelled(
                                        1023,
                                        "A-100",
                                        30,
                                        OrderStatus.CONFIRMED,
                                        CancelReason.OPERATOR)))
                .isEqualTo(
                        new NotificationDraft(
                                NotificationLevel.INFO, 1023L, "A-100", "주문 1023 취소"));
        assertThat(
                        render(
                                        orderCancelled(
                                                1023,
                                                "A-100",
                                                30,
                                                OrderStatus.PENDING,
                                                CancelReason.TIMEOUT))
                                .message())
                .isEqualTo("주문 1023 처리 시간 초과로 취소");
    }

    @Test
    void 출고와_재처리_요청() {
        assertThat(render(orderShipped(1023, "A-100", 30)))
                .isEqualTo(
                        new NotificationDraft(
                                NotificationLevel.SUCCESS, 1023L, "A-100", "주문 1023 출고 완료"));
        assertThat(render(orderRetryRequested(1023, "A-100", 30, 1)))
                .isEqualTo(
                        new NotificationDraft(
                                NotificationLevel.INFO, 1023L, "A-100", "주문 1023 재처리 요청"));
    }

    @Test
    void 입고는_주문_없이_품목과_가용_수량을_보여준다() {
        assertThat(render(stockReceived(7, "A-100", 50, Snapshot.of(50, 0, 3))))
                .isEqualTo(
                        new NotificationDraft(
                                NotificationLevel.INFO, null, "A-100", "A-100 50개 입고 (가용 50)"));
    }

    @ParameterizedTest
    @MethodSource("notNotified")
    void 표에_없는_이벤트는_알림을_만들지_않는다(EventEnvelope e) {
        assertThat(messages.render(e)).isEmpty();
    }

    static Stream<EventEnvelope> notNotified() {
        Snapshot s = Snapshot.of(100, 30, 4);
        return Stream.of(
                orderCreated(1023, "A-100", 30),
                stockReserved(1023, "A-100", 30, s),
                stockReserveFailed(1023, "A-100", 30, StockShortReason.INSUFFICIENT, 3),
                stockReleased(1023, "A-100", 30, s),
                stockShipped(1023, "A-100", 30, s));
    }

    private NotificationDraft render(EventEnvelope e) {
        return messages.render(e).orElseThrow();
    }
}
