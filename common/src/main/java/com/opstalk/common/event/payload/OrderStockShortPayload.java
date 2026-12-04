package com.opstalk.common.event.payload;

import com.opstalk.common.event.type.StockShortReason;

/**
 * OrderStockShort 페이로드 (order-events). 계약: docs/04 4장 OrderStockShort
 *
 * <p>availableAtCheck: UNKNOWN_SKU 이면 null
 */
public record OrderStockShortPayload(
        long orderId,
        String customerName,
        String sku,
        int quantity,
        StockShortReason reason,
        Integer availableAtCheck) {}
