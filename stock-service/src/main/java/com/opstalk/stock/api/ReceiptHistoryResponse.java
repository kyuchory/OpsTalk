package com.opstalk.stock.api;

import com.opstalk.stock.application.ReceiptView;
import java.time.Instant;

/** 입고 이력 한 줄 (GET /stocks/{sku}/receipts) */
public record ReceiptHistoryResponse(
        long receiptId,
        String sku,
        int quantity,
        long receivedBy,
        String memo,
        Instant receivedAt) {

    public static ReceiptHistoryResponse from(ReceiptView v) {
        return new ReceiptHistoryResponse(
                v.receiptId(), v.sku(), v.quantity(), v.receivedBy(), v.memo(), v.receivedAt());
    }
}
