package com.opstalk.order.domain;

import com.opstalk.common.event.type.CustomerGrade;
import com.opstalk.common.event.type.OrderChannel;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.event.type.StockShortReason;
import java.time.Instant;

/** 주문 테스트 데이터. 값은 docs/04·06 예시와 같습니다 (OO상사, A-100 무선 바코드 스캐너 30개). */
public final class OrderFixtures {

    public static final Instant CREATED_AT = Instant.parse("2026-12-03T05:00:00Z");

    private OrderFixtures() {}

    public static Customer customer() {
        return Customer.create("OO상사", CustomerGrade.PRIORITY, CREATED_AT);
    }

    public static Order pending(Customer customer) {
        return Order.create(
                customer, "A-100", "무선 바코드 스캐너", 30, OrderChannel.MANUAL, 1L, CREATED_AT);
    }

    public static Order pending() {
        return pending(customer());
    }

    /** 실제 전이 메서드를 거쳐 원하는 상태로 만듭니다. */
    public static Order inStatus(OrderStatus status) {
        Order order = pending();
        switch (status) {
            case PENDING -> {}
            case CONFIRMED -> order.confirm(CREATED_AT);
            case STOCK_SHORT -> order.markStockShort(StockShortReason.INSUFFICIENT, CREATED_AT);
            case SHIPPED -> {
                order.confirm(CREATED_AT);
                order.ship(CREATED_AT);
            }
            case CANCELLED -> order.cancel(CREATED_AT);
            case TIMEOUT -> order.timeout(CREATED_AT);
        }
        return order;
    }
}
