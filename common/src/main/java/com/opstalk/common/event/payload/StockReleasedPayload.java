package com.opstalk.common.event.payload;

import com.opstalk.common.event.Snapshot;

/** StockReleased 페이로드 (stock-events). 계약: docs/04 5장 StockReleased */
public record StockReleasedPayload(long orderId, String sku, int quantity, Snapshot snapshot) {}
