package com.opstalk.common.event.payload;

import com.opstalk.common.event.Snapshot;

/** StockShipped 페이로드 (stock-events). 계약: docs/04 5장 StockShipped */
public record StockShippedPayload(long orderId, String sku, int quantity, Snapshot snapshot) {}
