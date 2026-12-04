package com.opstalk.common.event.type;

/** 예약 실패·보류 사유. OrderStockShort.reason, StockReserveFailed.reason 에 사용 */
public enum StockShortReason {
    /** 가용 재고 부족 */
    INSUFFICIENT,
    /** 품목 없음 */
    UNKNOWN_SKU
}
