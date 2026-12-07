package com.opstalk.agent.readmodel;

import java.time.Instant;

/** 품목별 재고 현황 (readmodel.stock_snapshot). productName 은 주문 이벤트로 채우므로 주문이 없던 품목은 null */
public record StockRow(
        String sku,
        String productName,
        int onHand,
        int reserved,
        int available,
        Instant updatedAt) {}
