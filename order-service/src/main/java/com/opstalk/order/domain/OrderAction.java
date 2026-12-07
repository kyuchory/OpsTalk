package com.opstalk.order.domain;

/** 운영자가 요청하는 주문 작업. 허용되지 않는 상태면 409 INVALID_ORDER_STATE 의 details.action 에 실립니다. */
public enum OrderAction {
    SHIP,
    CANCEL,
    RETRY
}
