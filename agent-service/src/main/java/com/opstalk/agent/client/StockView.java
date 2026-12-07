package com.opstalk.agent.client;

import java.time.Instant;

/** 재고 원본 (GET /stocks/{sku}, docs/06 4장) */
public record StockView(
        String sku,
        String productName,
        int onHand,
        int reserved,
        int available,
        Instant updatedAt) {}
