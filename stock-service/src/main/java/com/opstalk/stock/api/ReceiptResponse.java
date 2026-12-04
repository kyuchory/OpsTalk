package com.opstalk.stock.api;

import com.opstalk.stock.application.ReceiptResult;

/** 입고 응답 (docs/06 4장). 멱등성 재요청 때는 저장된 이 JSON 이 그대로 돌아갑니다. */
public record ReceiptResponse(long receiptId, String sku, int quantity, SnapshotResponse snapshot) {

    public record SnapshotResponse(int onHand, int reserved, int available) {}

    public static ReceiptResponse from(ReceiptResult r) {
        return new ReceiptResponse(
                r.receiptId(),
                r.sku(),
                r.quantity(),
                new SnapshotResponse(
                        r.numbers().onHand(), r.numbers().reserved(), r.numbers().available()));
    }
}
