package com.opstalk.order.application;

import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.EventTypes;
import com.opstalk.common.event.Topics;
import com.opstalk.common.event.payload.OrderConfirmedPayload;
import com.opstalk.common.event.payload.OrderStockShortPayload;
import com.opstalk.common.event.payload.StockReserveFailedPayload;
import com.opstalk.common.event.payload.StockReservedPayload;
import com.opstalk.common.inbox.InboxGuard;
import com.opstalk.common.outbox.OutboxAppender;
import com.opstalk.order.domain.Order;
import com.opstalk.order.infra.OrderRepository;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 재고 예약 결과 수신 (Saga, docs/05 1·2장). 수신 기록 → 주문 잠금 → 상태 변경 → 다음 이벤트 outbox 를 한 트랜잭션에서 합니다 (docs/07
 * 3장).
 *
 * <p>취소·타임아웃 뒤에 늦게 온 결과는 상태를 바꾸지 않고 수신 기록만 남깁니다. 엔티티가 {@code false} 를 돌려주는 경우입니다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderSagaService {

    private final OrderRepository orders;
    private final InboxGuard inbox;
    private final OutboxAppender outbox;
    private final EnvelopeReader envelopeReader;
    private final Clock clock;
    private final OrderSagaMetrics metrics;

    /** StockReserved → PENDING 이면 확정하고 OrderConfirmed 발행 */
    @Transactional
    public void onStockReserved(EventEnvelope e) {
        if (!inbox.tryMarkProcessed(e)) {
            return;
        }
        StockReservedPayload p = envelopeReader.payload(e, StockReservedPayload.class);
        Order order = lock(p.orderId());
        Instant pendingSince = order.getPendingSince();
        Instant now = clock.instant();

        if (!order.confirm(now)) {
            log.info("늦게 온 예약 결과 무시 orderId={} status={}", order.getOrderId(), order.getStatus());
            return;
        }
        outbox.append(
                Topics.ORDER_EVENTS,
                String.valueOf(order.getOrderId()),
                EventTypes.ORDER_CONFIRMED,
                new OrderConfirmedPayload(
                        order.getOrderId(),
                        order.getCustomerName(),
                        order.getSku(),
                        order.getQuantity()),
                e.operatorId());
        metrics.confirmedAfterCommit(pendingSince, now);
        log.info("주문 확정 orderId={} sku={}", order.getOrderId(), order.getSku());
    }

    /** StockReserveFailed → PENDING 이면 보류(STOCK_SHORT)하고 OrderStockShort 발행 */
    @Transactional
    public void onStockReserveFailed(EventEnvelope e) {
        if (!inbox.tryMarkProcessed(e)) {
            return;
        }
        StockReserveFailedPayload p = envelopeReader.payload(e, StockReserveFailedPayload.class);
        Order order = lock(p.orderId());
        Instant pendingSince = order.getPendingSince();
        Instant now = clock.instant();

        if (!order.markStockShort(p.reason(), now)) {
            log.info("늦게 온 예약 실패 무시 orderId={} status={}", order.getOrderId(), order.getStatus());
            return;
        }
        outbox.append(
                Topics.ORDER_EVENTS,
                String.valueOf(order.getOrderId()),
                EventTypes.ORDER_STOCK_SHORT,
                new OrderStockShortPayload(
                        order.getOrderId(),
                        order.getCustomerName(),
                        order.getSku(),
                        order.getQuantity(),
                        p.reason(),
                        p.available()),
                e.operatorId());
        metrics.stockShortAfterCommit(pendingSince, now);
        log.info(
                "주문 보류 orderId={} sku={} reason={} available={}",
                order.getOrderId(),
                order.getSku(),
                p.reason(),
                p.available());
    }

    // 같은 주문의 API 요청(취소 등)과 겹치지 않게 잠금. 없는 주문이면 예외 → 롤백(수신 기록 포함) → 공통 오류 처리기가 다시 시도
    private Order lock(long orderId) {
        return orders.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalStateException("예약 결과를 받은 주문이 없습니다: " + orderId));
    }
}
