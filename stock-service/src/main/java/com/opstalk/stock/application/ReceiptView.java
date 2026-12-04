package com.opstalk.stock.application;

import com.opstalk.stock.domain.StockReceipt;
import java.time.Instant;

/** 입고 이력 한 줄 */
public record ReceiptView(
        long receiptId,
        String sku,
        int quantity,
        long receivedBy,
        String memo,
        Instant receivedAt) {

    static ReceiptView from(StockReceipt r) {
        return new ReceiptView(
                r.getReceiptId(),
                r.getSku(),
                r.getQuantity(),
                r.getReceivedBy(),
                r.getMemo(),
                r.getReceivedAt());
    }
}
