package com.opstalk.common.event.payload;

import com.opstalk.common.event.type.StockShortReason;

/**
 * StockReserveFailed 페이로드 (stock-events). 계약: docs/04 5장 StockReserveFailed
 *
 * <p>available: UNKNOWN_SKU 이면 null. 수량이 바뀌지 않았으므로 snapshot 이 없습니다.
 */
public record StockReserveFailedPayload(
        long orderId, String sku, int quantity, StockShortReason reason, Integer available) {}
