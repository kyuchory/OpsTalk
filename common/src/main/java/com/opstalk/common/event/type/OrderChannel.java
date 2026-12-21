package com.opstalk.common.event.type;

/** 주문 출처 */
public enum OrderChannel {
    /** 운영자가 AI로 등록 (거래처 수주) */
    MANUAL,
    /** 외부 채널 시뮬레이터 */
    EXTERNAL
}
