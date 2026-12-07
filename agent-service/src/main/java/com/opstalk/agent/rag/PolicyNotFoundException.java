package com.opstalk.agent.rag;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;

/** 없는 정책 문서. 전용 코드 없이 공통 404 {@code NOT_FOUND} (에러 코드 계약을 늘리지 않음) */
public class PolicyNotFoundException extends BusinessException {

    public PolicyNotFoundException(String docId) {
        super(ErrorCode.NOT_FOUND, "정책 문서 " + docId + " 을(를) 찾을 수 없습니다.");
    }
}
