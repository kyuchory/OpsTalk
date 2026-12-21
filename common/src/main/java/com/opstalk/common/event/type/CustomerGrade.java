package com.opstalk.common.event.type;

/** 거래처 등급. 재처리 우선순위 판단에 사용 (docs/02 customer.grade) */
public enum CustomerGrade {
    /** 우선 거래처 */
    PRIORITY,
    /** 일반 거래처 */
    NORMAL
}
