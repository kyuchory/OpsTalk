package com.opstalk.notification.application;

import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.EventTypes;
import com.opstalk.common.event.payload.OrderCancelledPayload;
import com.opstalk.common.event.payload.OrderConfirmedPayload;
import com.opstalk.common.event.payload.OrderRetryRequestedPayload;
import com.opstalk.common.event.payload.OrderShippedPayload;
import com.opstalk.common.event.payload.OrderStockShortPayload;
import com.opstalk.common.event.payload.StockReceivedPayload;
import com.opstalk.common.event.type.CancelReason;
import com.opstalk.notification.domain.NotificationDraft;
import com.opstalk.notification.domain.NotificationLevel;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 이벤트 → 알림 문구·레벨 (docs/06 5장 표, docs/04 6장 구독 매트릭스). 표에 없는 이벤트(OrderCreated, Stock* 결과 등)는 알림을 만들지
 * 않습니다.
 */
@Component
@RequiredArgsConstructor
public class NotificationMessages {

    private final EnvelopeReader envelopeReader;

    public Optional<NotificationDraft> render(EventEnvelope e) {
        return Optional.ofNullable(
                switch (e.eventType()) {
                    case EventTypes.ORDER_CONFIRMED ->
                            confirmed(payload(e, OrderConfirmedPayload.class));
                    case EventTypes.ORDER_STOCK_SHORT ->
                            stockShort(payload(e, OrderStockShortPayload.class));
                    case EventTypes.ORDER_CANCELLED ->
                            cancelled(payload(e, OrderCancelledPayload.class));
                    case EventTypes.ORDER_SHIPPED -> shipped(payload(e, OrderShippedPayload.class));
                    case EventTypes.ORDER_RETRY_REQUESTED ->
                            retry(payload(e, OrderRetryRequestedPayload.class));
                    case EventTypes.STOCK_RECEIVED ->
                            received(payload(e, StockReceivedPayload.class));
                    default -> null;
                });
    }

    private NotificationDraft confirmed(OrderConfirmedPayload p) {
        return new NotificationDraft(
                NotificationLevel.SUCCESS,
                p.orderId(),
                p.sku(),
                "%s 주문 %d (%s %d개) 확정"
                        .formatted(p.customerName(), p.orderId(), p.sku(), p.quantity()));
    }

    private NotificationDraft stockShort(OrderStockShortPayload p) {
        // UNKNOWN_SKU 면 확인 시점 가용 수량이 없음 (docs/04 OrderStockShort)
        String message =
                p.availableAtCheck() == null
                        ? "%s 주문 %d 등록되지 않은 품목(%s)으로 보류"
                                .formatted(p.customerName(), p.orderId(), p.sku())
                        : "%s 주문 %d 재고 부족으로 보류 (가용 %d개)"
                                .formatted(p.customerName(), p.orderId(), p.availableAtCheck());
        return new NotificationDraft(NotificationLevel.WARN, p.orderId(), p.sku(), message);
    }

    private NotificationDraft cancelled(OrderCancelledPayload p) {
        String message =
                p.reason() == CancelReason.TIMEOUT
                        ? "주문 %d 처리 시간 초과로 취소".formatted(p.orderId())
                        : "주문 %d 취소".formatted(p.orderId());
        return new NotificationDraft(NotificationLevel.INFO, p.orderId(), p.sku(), message);
    }

    private NotificationDraft shipped(OrderShippedPayload p) {
        return new NotificationDraft(
                NotificationLevel.SUCCESS,
                p.orderId(),
                p.sku(),
                "주문 %d 출고 완료".formatted(p.orderId()));
    }

    private NotificationDraft retry(OrderRetryRequestedPayload p) {
        return new NotificationDraft(
                NotificationLevel.INFO,
                p.orderId(),
                p.sku(),
                "주문 %d 재처리 요청".formatted(p.orderId()));
    }

    private NotificationDraft received(StockReceivedPayload p) {
        return new NotificationDraft(
                NotificationLevel.INFO,
                null,
                p.sku(),
                "%s %d개 입고 (가용 %d)".formatted(p.sku(), p.quantity(), p.snapshot().available()));
    }

    private <T> T payload(EventEnvelope e, Class<T> type) {
        return envelopeReader.payload(e, type);
    }
}
