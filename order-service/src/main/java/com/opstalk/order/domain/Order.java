package com.opstalk.order.domain;

import com.opstalk.common.event.type.OrderChannel;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.event.type.StockShortReason;
import com.opstalk.order.domain.exception.InvalidStateTransitionException;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 주문 (1주문 = 1품목). 상태는 아래 업무 메서드로만 바뀌며, 규칙은 docs/03 1장 표와 1:1 입니다.
 *
 * <p>운영자 요청(출고·취소·재처리)은 허용되지 않으면 {@link InvalidStateTransitionException}(409), 이벤트·스케줄러에 의한
 * 전이(확정·보류·타임아웃)는 {@code false} 를 돌려줍니다. 이벤트는 늦게·중복으로 오는 게 정상이라 예외를 던지면 재시도만 반복되기 때문입니다.
 *
 * <p>거래처는 ID 로만 참조하고, 이름·품명은 주문 당시 값을 복사해 둡니다(스냅샷).
 */
@Entity
@Table(name = "orders")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long orderId;

    private Long customerId;

    private String customerName;

    private String sku;

    private String productName;

    private int quantity;

    @Enumerated(EnumType.STRING)
    private OrderStatus status;

    @Enumerated(EnumType.STRING)
    private StockShortReason shortReason;

    private int retryCount;

    @Enumerated(EnumType.STRING)
    private OrderChannel channel;

    /** 등록 운영자. 외부 채널(시뮬레이터) 주문은 null */
    private Long createdBy;

    /** 마지막으로 PENDING 이 된 시각. 타임아웃(10분) 판단 기준 */
    private Instant pendingSince;

    private Instant createdAt;

    private Instant updatedAt;

    /** 등록: 항상 PENDING 으로 시작하고, 타임아웃 계산을 시작합니다. */
    public static Order create(
            Customer customer,
            String sku,
            String productName,
            int quantity,
            OrderChannel channel,
            Long createdBy,
            Instant now) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("주문 수량은 1 이상이어야 합니다: " + quantity);
        }
        Order order = new Order();
        order.customerId = customer.getCustomerId();
        order.customerName = customer.getName();
        order.sku = sku;
        order.productName = productName;
        order.quantity = quantity;
        order.status = OrderStatus.PENDING;
        order.channel = channel;
        order.createdBy = createdBy;
        order.pendingSince = now;
        order.createdAt = now;
        order.updatedAt = now;
        return order;
    }

    /** 재고 예약 성공(StockReserved). 취소·타임아웃 후 늦게 왔거나 중복이면 false */
    public boolean confirm(Instant now) {
        if (status != OrderStatus.PENDING) {
            return false;
        }
        changeStatus(OrderStatus.CONFIRMED, now);
        return true;
    }

    /** 재고 예약 실패(StockReserveFailed) → 보류. PENDING 이 아니면 false */
    public boolean markStockShort(StockShortReason reason, Instant now) {
        if (status != OrderStatus.PENDING) {
            return false;
        }
        changeStatus(OrderStatus.STOCK_SHORT, now);
        shortReason = reason;
        return true;
    }

    /** 재처리: 보류(STOCK_SHORT)에서만. 타임아웃 계산을 새로 시작합니다. */
    public void retry(Instant now) {
        require(OrderStatus.STOCK_SHORT, OrderAction.RETRY);
        changeStatus(OrderStatus.PENDING, now);
        retryCount++;
        shortReason = null;
        pendingSince = now;
    }

    /** 출고: 확정(CONFIRMED)에서만 */
    public void ship(Instant now) {
        require(OrderStatus.CONFIRMED, OrderAction.SHIP);
        changeStatus(OrderStatus.SHIPPED, now);
    }

    /**
     * 취소: 출고 전 상태(PENDING·STOCK_SHORT·CONFIRMED)에서만.
     *
     * @return 취소 직전 상태. OrderCancelled 와 취소 응답의 previousStatus 로 실립니다. (재고 측은 이 값이 아니라 자기 예약 행의 상태로
     *     해제 여부를 판단합니다.)
     */
    public OrderStatus cancel(Instant now) {
        if (status != OrderStatus.PENDING
                && status != OrderStatus.STOCK_SHORT
                && status != OrderStatus.CONFIRMED) {
            throw new InvalidStateTransitionException(orderId, status, OrderAction.CANCEL);
        }
        OrderStatus previous = status;
        changeStatus(OrderStatus.CANCELLED, now);
        return previous;
    }

    /** 타임아웃(스케줄러). 스캔한 뒤 확정·취소로 바뀌었으면 false */
    public boolean timeout(Instant now) {
        if (status != OrderStatus.PENDING) {
            return false;
        }
        changeStatus(OrderStatus.TIMEOUT, now);
        return true;
    }

    private void require(OrderStatus expected, OrderAction action) {
        if (status != expected) {
            throw new InvalidStateTransitionException(orderId, status, action);
        }
    }

    private void changeStatus(OrderStatus next, Instant now) {
        status = next;
        updatedAt = now;
    }
}
