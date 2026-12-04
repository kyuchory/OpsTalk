package com.opstalk.agent.action;

/** 확인 카드 항목 상태 */
public enum ItemStatus {
    /** 실행 전 */
    WAITING,
    /** 성공 */
    DONE,
    /** 실패 */
    FAILED,
    /** 운영자가 체크 해제 */
    SKIPPED
}
