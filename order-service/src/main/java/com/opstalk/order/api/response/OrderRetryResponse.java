package com.opstalk.order.api.response;

import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.order.application.view.OrderView;

/** POST /orders/{id}/retry 202 응답 (docs/06 3장). 예약 결과는 이벤트로 나중에 결정되므로 PENDING */
public record OrderRetryResponse(long orderId, OrderStatus status, int retryCount) {

    public static OrderRetryResponse from(OrderView v) {
        return new OrderRetryResponse(v.orderId(), v.status(), v.retryCount());
    }
}
