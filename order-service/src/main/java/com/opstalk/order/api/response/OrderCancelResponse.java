package com.opstalk.order.api.response;

import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.order.application.view.OrderCancelView;

/** POST /orders/{id}/cancel 200 응답 (docs/06 3장) */
public record OrderCancelResponse(long orderId, OrderStatus status, OrderStatus previousStatus) {

    public static OrderCancelResponse from(OrderCancelView v) {
        return new OrderCancelResponse(v.orderId(), v.status(), v.previousStatus());
    }
}
