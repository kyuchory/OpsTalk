package com.opstalk.order.application.view;

import com.opstalk.common.event.type.OrderChannel;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.event.type.StockShortReason;
import com.opstalk.order.domain.Order;
import java.time.Instant;

/** 주문 원본 조회 결과 */
public record OrderView(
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

    public static OrderView from(Order order) {
        return new OrderView(
                order.getOrderId(),
                order.getCustomerId(),
                order.getCustomerName(),
                order.getSku(),
                order.getProductName(),
                order.getQuantity(),
                order.getStatus(),
                order.getShortReason(),
                order.getRetryCount(),
                order.getChannel(),
                order.getCreatedBy(),
                order.getCreatedAt(),
                order.getUpdatedAt());
    }
}
