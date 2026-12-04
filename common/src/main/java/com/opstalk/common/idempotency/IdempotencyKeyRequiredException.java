package com.opstalk.common.idempotency;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;

/** 쓰기 API 에 {@code Idempotency-Key} 헤더가 없음 (400) */
public class IdempotencyKeyRequiredException extends BusinessException {

    public IdempotencyKeyRequiredException() {
        super(ErrorCode.IDEMPOTENCY_KEY_REQUIRED);
    }
}
