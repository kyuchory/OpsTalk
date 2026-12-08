package com.opstalk.order.application;

import com.opstalk.common.event.EventTypes;
import com.opstalk.common.event.Topics;
import com.opstalk.common.event.payload.OrderCancelledPayload;
import com.opstalk.common.event.type.CancelReason;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.outbox.OutboxAppender;
import com.opstalk.order.domain.Order;
import com.opstalk.order.infra.OrderRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 주문 타임아웃 (docs/03 1장, docs/05 7장). PENDING 으로 {@code order.pending-timeout}(기본 10분) 넘게 예약 결과를 못 받은
 * 주문을 TIMEOUT 으로 바꾸고, 혹시 잡힌 예약이 풀리도록 OrderCancelled(reason=TIMEOUT) 를 발행합니다.
 *
 * <p>스케줄러가 한 건씩 부르며 건마다 트랜잭션을 나눕니다. 여러 주문을 한 트랜잭션에서 잠그면 교착 상태가 생길 수 있기 때문입니다 (docs/07 11장).
 */
@Slf4j
@Service
public class OrderTimeoutService {

    private final OrderRepository orders;
    private final OutboxAppender outbox;
    private final Clock clock;
    private final Duration pendingTimeout;

    public OrderTimeoutService(
            OrderRepository orders,
            OutboxAppender outbox,
            Clock clock,
            @Value("${order.pending-timeout:PT10M}") Duration pendingTimeout) {
        this.orders = orders;
        this.outbox = outbox;
        this.clock = clock;
        this.pendingTimeout = pendingTimeout;
    }

    /** 마지막으로 PENDING 이 된 지 기준 시간이 지난 주문 ID. 잠그지 않음 */
    @Transactional(readOnly = true)
    public List<Long> findCandidates() {
        return orders.findTimeoutCandidates(
                OrderStatus.PENDING, clock.instant().minus(pendingTimeout));
    }

    /**
     * 한 건 처리. 잠근 뒤 다시 확인하므로, 스캔 이후 확정·보류·취소됐거나 다른 서버가 먼저 처리했으면 아무것도 하지 않습니다.
     *
     * @return TIMEOUT 으로 바꿨으면 true
     */
    @Transactional
    public boolean timeout(long orderId) {
        Order order = orders.findByIdForUpdate(orderId).orElse(null);
        if (order == null || !order.timeout(clock.instant())) {
            return false;
        }
        outbox.append(
                Topics.ORDER_EVENTS,
                String.valueOf(orderId),
                EventTypes.ORDER_CANCELLED,
                new OrderCancelledPayload(
                        orderId,
                        order.getCustomerName(),
                        order.getSku(),
                        order.getQuantity(),
                        OrderStatus.PENDING,
                        CancelReason.TIMEOUT),
                null); // 시스템 처리 (docs/04 operatorId)
        log.info(
                "주문 타임아웃 orderId={} sku={} pendingSince={}",
                orderId,
                order.getSku(),
                order.getPendingSince());
        return true;
    }
}
