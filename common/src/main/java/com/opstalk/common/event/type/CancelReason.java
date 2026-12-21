package com.opstalk.common.event.type;

/** 취소 사유. OrderCancelled.reason 에 사용 */
public enum CancelReason {
    /** 운영자 취소 */
    OPERATOR,
    /** PENDING 10분 경과 */
    TIMEOUT
}
