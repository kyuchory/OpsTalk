package com.opstalk.common.event.payload;

import com.opstalk.common.event.type.CustomerGrade;
import com.opstalk.common.event.type.OrderChannel;
import java.time.Instant;

/** OrderCreated 페이로드 (order-events). 계약: docs/04 4장 OrderCreated */
public record OrderCreatedPayload(
        long orderId,
        long customerId,
        String customerName,
        CustomerGrade customerGrade,
        String sku,
        String productName,
        int quantity,
        OrderChannel channel,
        Instant createdAt) {}
