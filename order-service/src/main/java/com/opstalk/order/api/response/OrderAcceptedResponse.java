package com.opstalk.order.api.response;

import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.order.application.view.OrderView;
import java.time.Instant;

/** POST /orders 202 응답 (docs/06 3장). 예약 결과는 이벤트로 나중에 결정되므로 항상 PENDING */
public record OrderAcceptedResponse(long orderId, OrderStatus status, Instant createdAt) {

    public static OrderAcceptedResponse from(OrderView v) {
        return new OrderAcceptedResponse(v.orderId(), v.status(), v.createdAt());
    }
}
