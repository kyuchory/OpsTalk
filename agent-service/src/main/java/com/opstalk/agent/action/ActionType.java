package com.opstalk.agent.action;

/** 확인 작업 종류 (docs/08 7.1 제안 도구와 1:1) */
public enum ActionType {
    /** 주문 등록 */
    ORDER,
    /** 입고 */
    RECEIVE,
    /** 보류 주문 재처리 */
    RETRY,
    /** 출고 */
    SHIP,
    /** 취소 */
    CANCEL
}
