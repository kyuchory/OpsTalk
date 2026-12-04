package com.opstalk.stock.domain;

/** 주문별 예약 상태 (docs/03). 해제·출고는 RESERVED 일 때만 가능합니다. */
public enum ReservationStatus {
    RESERVED,
    RELEASED,
    SHIPPED
}
