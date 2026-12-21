package com.opstalk.projector.application;

import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.EventTypes;
import com.opstalk.common.event.payload.OrderCancelledPayload;
import com.opstalk.common.event.payload.OrderCreatedPayload;
import com.opstalk.common.event.payload.OrderStockShortPayload;
import com.opstalk.common.event.type.CancelReason;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.inbox.InboxGuard;
import com.opstalk.projector.infra.OrderStatusRepository;
import com.opstalk.projector.infra.StockSnapshotRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** order-events → readmodel.order_status (docs/09 3·4장) */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderProjection {

    private final InboxGuard inbox;
    private final EnvelopeReader envelopeReader;
    private final OrderStatusRepository orderStatus;
    private final StockSnapshotRepository stockSnapshot;

    /**
     * @return 반영했으면 true, 중복·관심 없는 이벤트면 false
     */
    @Transactional
    public boolean apply(EventEnvelope e) {
        if (!inbox.tryMarkProcessed(e)) {
            return false; // 같은 이벤트 재전달
        }
        long orderId = Long.parseLong(e.aggregateId());
        switch (e.eventType()) {
            case EventTypes.ORDER_CREATED -> {
                OrderCreatedPayload p = envelopeReader.payload(e, OrderCreatedPayload.class);
                orderStatus.insertPending(p, e.occurredAt());
                stockSnapshot.fillProductNameIfMissing(p.sku(), p.productName());
                log.info("주문 현황 추가 orderId={} sku={}", orderId, p.sku());
                return true;
            }
            case EventTypes.ORDER_CONFIRMED -> {
                return update(orderId, OrderStatus.CONFIRMED, null, e);
            }
            case EventTypes.ORDER_STOCK_SHORT -> {
                OrderStockShortPayload p = envelopeReader.payload(e, OrderStockShortPayload.class);
                return update(orderId, OrderStatus.STOCK_SHORT, p.reason().name(), e);
            }
            case EventTypes.ORDER_RETRY_REQUESTED -> {
                return update(orderId, OrderStatus.PENDING, null, e);
            }
            case EventTypes.ORDER_SHIPPED -> {
                return update(orderId, OrderStatus.SHIPPED, null, e);
            }
            case EventTypes.ORDER_CANCELLED -> {
                OrderCancelledPayload p = envelopeReader.payload(e, OrderCancelledPayload.class);
                OrderStatus status =
                        p.reason() == CancelReason.TIMEOUT
                                ? OrderStatus.TIMEOUT
                                : OrderStatus.CANCELLED;
                return update(orderId, status, null, e);
            }
            default -> {
                return false; // 관심 없는 이벤트: processed 기록만 남기고 커밋
            }
        }
    }

    private boolean update(long orderId, OrderStatus status, String reason, EventEnvelope e) {
        int updated = orderStatus.updateStatus(orderId, status.name(), reason, e.occurredAt());
        if (updated == 0) {
            // 같은 주문 이벤트는 순서가 보장되므로 정상이라면 생기지 않음. 재구축 중 보관 기간이 지난 경우 등
            log.warn("주문 행 없음, 상태 반영 건너뜀 orderId={} eventType={}", orderId, e.eventType());
            return false;
        }
        log.info("주문 현황 반영 orderId={} status={}", orderId, status);
        return true;
    }
}
