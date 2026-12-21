package com.opstalk.agent.client;

import com.opstalk.common.event.type.OrderChannel;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.event.type.StockShortReason;
import java.time.Instant;

/** 주문 원본 (GET /orders/{orderId}, docs/06 3장) */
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
        Instant updatedAt) {}
