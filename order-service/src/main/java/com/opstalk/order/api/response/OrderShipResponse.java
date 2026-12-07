package com.opstalk.order.api.response;

import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.order.application.view.OrderView;

/** POST /orders/{id}/ship 200 응답 (docs/06 3장) */
public record OrderShipResponse(long orderId, OrderStatus status) {

    public static OrderShipResponse from(OrderView v) {
        return new OrderShipResponse(v.orderId(), v.status());
    }
}
