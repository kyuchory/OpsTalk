package com.opstalk.order.api.response;

import com.opstalk.common.event.type.OrderChannel;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.event.type.StockShortReason;
import com.opstalk.order.application.view.OrderView;
import java.time.Instant;

/** GET /orders/{orderId} 응답 (docs/06 3장) */
public record OrderResponse(
        long orderId,
        long customerId,
        String customerName,
        String sku,
        String productName,
        int quantity,
        OrderStatus status,
        StockShortReason shortReason,
        int retryCount,
        OrderChannel channel,
        Long createdBy,
        Instant createdAt,
        Instant updatedAt) {

    public static OrderResponse from(OrderView v) {
        return new OrderResponse(
                v.orderId(),
                v.customerId(),
                v.customerName(),
                v.sku(),
                v.productName(),
                v.quantity(),
                v.status(),
                v.shortReason(),
                v.retryCount(),
                v.channel(),
                v.createdBy(),
                v.createdAt(),
                v.updatedAt());
    }
}
