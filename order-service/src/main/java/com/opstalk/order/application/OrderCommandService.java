package com.opstalk.order.application;

import com.opstalk.common.event.EventTypes;
import com.opstalk.common.event.Topics;
import com.opstalk.common.event.payload.OrderCancelledPayload;
import com.opstalk.common.event.payload.OrderCreatedPayload;
import com.opstalk.common.event.payload.OrderRetryRequestedPayload;
import com.opstalk.common.event.payload.OrderShippedPayload;
import com.opstalk.common.event.type.CancelReason;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.outbox.OutboxAppender;
import com.opstalk.order.application.view.OrderCancelView;
import com.opstalk.order.application.view.OrderView;
import com.opstalk.order.domain.Customer;
import com.opstalk.order.domain.Order;
import com.opstalk.order.domain.exception.CustomerNotFoundException;
import com.opstalk.order.domain.exception.OrderBusyException;
import com.opstalk.order.domain.exception.OrderNotFoundException;
import com.opstalk.order.infra.CustomerRepository;
import com.opstalk.order.infra.OrderRepository;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderCommandService {

    private final OrderRepository orders;
    private final CustomerRepository customers;
    private final OutboxAppender outbox;
    private final Clock clock;

    /**
     * 주문 등록: PENDING 으로 저장하고 OrderCreated 를 같은 트랜잭션에서 outbox 에 기록합니다. 예약 결과는 재고 서비스가 이벤트로 알려 줍니다
     * (Saga, docs/05).
     *
     * <p>API 에서 부를 때는 {@code IdempotencyExecutor} 가 연 트랜잭션에 참여하므로, 같은 키로 다시 와도 여기까지 오지 않습니다
     * (docs/07 7장).
     *
     * @param operatorId 등록 운영자. 외부 채널(시뮬레이터)이면 null
     */
    @Transactional
    public OrderView create(CreateOrderCommand command, Long operatorId) {
        Customer customer =
                customers
                        .findById(command.customerId())
                        .orElseThrow(() -> new CustomerNotFoundException(command.customerId()));
        Order order =
                orders.save(
                        Order.create(
                                customer,
                                command.sku(),
                                command.productName(),
                                command.quantity(),
                                command.channel(),
                                operatorId,
                                clock.instant()));

        outbox.append(
                Topics.ORDER_EVENTS,
                String.valueOf(order.getOrderId()),
                EventTypes.ORDER_CREATED,
                createdPayload(order, customer),
                operatorId);

        log.info(
                "주문 등록 orderId={} customerId={} sku={} quantity={} channel={} operatorId={}",
                order.getOrderId(),
                customer.getCustomerId(),
                order.getSku(),
                order.getQuantity(),
                order.getChannel(),
                operatorId);
        return OrderView.from(order);
    }

    /** 출고: CONFIRMED → SHIPPED, OrderShipped (재고 측이 출고 차감) */
    @Transactional
    public OrderView ship(long orderId, long operatorId) {
        Order order = lock(orderId);
        order.ship(clock.instant());
        outbox.append(
                Topics.ORDER_EVENTS,
                String.valueOf(orderId),
                EventTypes.ORDER_SHIPPED,
                new OrderShippedPayload(
                        orderId, order.getCustomerName(), order.getSku(), order.getQuantity()),
                operatorId);
        log.info("주문 출고 orderId={} operatorId={}", orderId, operatorId);
        return OrderView.from(order);
    }

    /**
     * 운영자 취소: PENDING·STOCK_SHORT·CONFIRMED → CANCELLED, OrderCancelled(reason=OPERATOR). 재고 측이 예약을
     * 풀거나(보상), 예약 전이면 방어행을 남깁니다. 프로젝터는 reason 으로 CANCELLED·TIMEOUT 을 구분하므로 반드시 OPERATOR 로 보냅니다.
     *
     * @param memo 취소 사유 메모. 저장 컬럼이 없어 로그에만 남깁니다
     */
    @Transactional
    public OrderCancelView cancel(long orderId, String memo, long operatorId) {
        Order order = lock(orderId);
        OrderStatus previous = order.cancel(clock.instant());
        outbox.append(
                Topics.ORDER_EVENTS,
                String.valueOf(orderId),
                EventTypes.ORDER_CANCELLED,
                new OrderCancelledPayload(
                        orderId,
                        order.getCustomerName(),
                        order.getSku(),
                        order.getQuantity(),
                        previous,
                        CancelReason.OPERATOR),
                operatorId);
        log.info(
                "주문 취소 orderId={} previousStatus={} operatorId={} memo={}",
                orderId,
                previous,
                operatorId,
                memo);
        return new OrderCancelView(orderId, order.getStatus(), previous);
    }

    /** 재처리: STOCK_SHORT → PENDING(retryCount+1, 타임아웃 다시 시작), OrderRetryRequested (재고 측이 다시 예약) */
    @Transactional
    public OrderView retry(long orderId, long operatorId) {
        Order order = lock(orderId);
        order.retry(clock.instant());
        outbox.append(
                Topics.ORDER_EVENTS,
                String.valueOf(orderId),
                EventTypes.ORDER_RETRY_REQUESTED,
                new OrderRetryRequestedPayload(
                        orderId, order.getSku(), order.getQuantity(), order.getRetryCount()),
                operatorId);
        log.info(
                "주문 재처리 orderId={} retryCount={} operatorId={}",
                orderId,
                order.getRetryCount(),
                operatorId);
        return OrderView.from(order);
    }

    /**
     * 주문 잠금(최대 3초 대기). 넘기면 PostgreSQL 이 55P03 을 내고 Spring 이 {@link
     * PessimisticLockingFailureException} 으로 바꾸며, 이를 409 ORDER_BUSY 로 바꿉니다 (docs/07 3장). 트랜잭션은 이미
     * 실패 상태라 그대로 롤백됩니다.
     */
    private Order lock(long orderId) {
        try {
            return orders.findByIdForUpdate(orderId)
                    .orElseThrow(() -> new OrderNotFoundException(orderId));
        } catch (PessimisticLockingFailureException e) {
            log.warn("주문 잠금 대기 초과 orderId={}", orderId);
            throw new OrderBusyException(orderId, e);
        }
    }

    // 등급은 재고 서비스·프로젝터가 우선순위 판단에 쓰므로 등록 시점 값을 함께 실음 (docs/04 4장)
    private static OrderCreatedPayload createdPayload(Order order, Customer customer) {
        return new OrderCreatedPayload(
                order.getOrderId(),
                customer.getCustomerId(),
                order.getCustomerName(),
                customer.getGrade(),
                order.getSku(),
                order.getProductName(),
                order.getQuantity(),
                order.getChannel(),
                order.getCreatedAt());
    }
}
