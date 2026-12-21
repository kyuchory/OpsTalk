package com.opstalk.common.event.payload;

import com.opstalk.common.event.Snapshot;

/** StockReceived 페이로드 (stock-events). 계약: docs/04 5장 StockReceived */
public record StockReceivedPayload(
        long receiptId, String sku, String productName, int quantity, Snapshot snapshot) {}
