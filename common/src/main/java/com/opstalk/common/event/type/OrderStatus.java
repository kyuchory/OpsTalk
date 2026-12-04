package com.opstalk.common.event.type;

/** 주문 상태 (docs/03 1장). 이벤트(previousStatus)와 API 응답에 함께 쓰는 계약 값 */
public enum OrderStatus {
    PENDING,
    CONFIRMED,
    STOCK_SHORT,
    SHIPPED,
    CANCELLED,
    /** PENDING 10분 경과 */
    TIMEOUT
}
