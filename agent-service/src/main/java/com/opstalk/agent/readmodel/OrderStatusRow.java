package com.opstalk.agent.readmodel;

import com.opstalk.common.event.type.CustomerGrade;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.event.type.StockShortReason;
import java.time.Instant;

/** 주문별 현황 (readmodel.order_status) */
public record OrderStatusRow(
        long orderId,
        long customerId,
        String customerName,
        CustomerGrade customerGrade,
        String sku,
        String productName,
        int quantity,
        OrderStatus status,
        StockShortReason shortReason,
        Instant createdAt,
        Instant updatedAt) {}
