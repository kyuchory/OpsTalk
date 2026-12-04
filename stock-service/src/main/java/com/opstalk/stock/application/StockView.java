package com.opstalk.stock.application;

import com.opstalk.stock.domain.Product;
import com.opstalk.stock.domain.Stock;
import java.time.Instant;

/** 재고 원본 조회 결과 */
public record StockView(
        String sku,
        String productName,
        int onHand,
        int reserved,
        int available,
        Instant updatedAt) {

    static StockView of(Product product, Stock stock) {
        return new StockView(
                stock.getSku(),
                product.getName(),
                stock.getOnHand(),
                stock.getReserved(),
                stock.getAvailable(),
                stock.getUpdatedAt());
    }
}
