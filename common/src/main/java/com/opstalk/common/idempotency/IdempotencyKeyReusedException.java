package com.opstalk.common.idempotency;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.util.Map;

/** 같은 키로 다른 요청(경로·본문)을 보냄 (422) */
public class IdempotencyKeyReusedException extends BusinessException {

    public IdempotencyKeyReusedException(String key) {
        super(
                ErrorCode.IDEMPOTENCY_KEY_REUSED,
                ErrorCode.IDEMPOTENCY_KEY_REUSED.defaultMessage(),
                Map.of("idempotencyKey", key));
    }
}
