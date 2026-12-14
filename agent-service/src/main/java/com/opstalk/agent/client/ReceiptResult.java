package com.opstalk.agent.client;

/**
 * 입고 응답 (POST /stocks/{sku}/receipts 201, docs/06 4장).
 *
 * @param snapshot 입고 직후 재고. 후속 제안(26)이 담을 수 있는 보류 주문을 고를 때 씀
 */
public record ReceiptResult(long receiptId, String sku, int quantity, Snapshot snapshot) {

    public record Snapshot(int onHand, int reserved, int available) {}
}
