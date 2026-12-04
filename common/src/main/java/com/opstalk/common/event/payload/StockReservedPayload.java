package com.opstalk.common.event.payload;

import com.opstalk.common.event.Snapshot;

/** StockReserved 페이로드 (stock-events). 계약: docs/04 5장 StockReserved */
public record StockReservedPayload(long orderId, String sku, int quantity, Snapshot snapshot) {}
