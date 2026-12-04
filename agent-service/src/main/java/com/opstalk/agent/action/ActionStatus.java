package com.opstalk.agent.action;

/** 확인 작업 상태 (docs/03 확인 작업 상태 전이) */
public enum ActionStatus {
    /** 제안됨, 운영자 확인 대기 */
    PROPOSED,
    /** 확인 후 실행 중 */
    EXECUTING,
    /** 모든 항목 성공 */
    DONE,
    /** 일부 실패 (retry-failed 가능) */
    PARTIAL,
    /** 모든 항목 실패 */
    FAILED,
    /** 운영자 거절 */
    REJECTED,
    /** 5분 경과 */
    EXPIRED
}
