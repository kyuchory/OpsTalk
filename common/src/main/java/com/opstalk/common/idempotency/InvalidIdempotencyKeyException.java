package com.opstalk.common.idempotency;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.util.Map;

/** 키가 너무 김 (400, 최대 {@value IdempotencyExecutor#MAX_KEY_LENGTH}자 — docs/06 1.2) */
public class InvalidIdempotencyKeyException extends BusinessException {

    public InvalidIdempotencyKeyException() {
        super(
                ErrorCode.VALIDATION_FAILED,
                "Idempotency-Key 는 %d자 이하여야 합니다.".formatted(IdempotencyExecutor.MAX_KEY_LENGTH),
                Map.of("header", IdempotencyExecutor.HEADER));
    }
}
