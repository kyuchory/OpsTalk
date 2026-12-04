package com.opstalk.stock.application;

import com.opstalk.stock.domain.StockNumbers;

/** 입고 결과: 입고 번호와 변경 직후 재고 수치 */
public record ReceiptResult(
        long receiptId, String sku, String productName, int quantity, StockNumbers numbers) {}
