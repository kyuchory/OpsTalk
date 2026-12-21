package com.opstalk.common.idempotency;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.util.Map;

/** 같은 키의 첫 요청이 아직 끝나지 않음 (409). 기다리는 시간이 {@code lock-timeout} 을 넘으면 발생 */
public class IdempotencyInProgressException extends BusinessException {

    public IdempotencyInProgressException(String key) {
        super(
                ErrorCode.IDEMPOTENCY_IN_PROGRESS,
                ErrorCode.IDEMPOTENCY_IN_PROGRESS.defaultMessage(),
                Map.of("idempotencyKey", key));
    }
}
