package com.opstalk.stock.api;

import com.opstalk.stock.application.StockView;
import java.time.Instant;

public record StockResponse(
        String sku,
        String productName,
        int onHand,
        int reserved,
        int available,
        Instant updatedAt) {

    public static StockResponse from(StockView v) {
        return new StockResponse(
                v.sku(), v.productName(), v.onHand(), v.reserved(), v.available(), v.updatedAt());
    }
}
