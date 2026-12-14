package com.opstalk.agent.action;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.util.Map;
import java.util.UUID;

/** 제안 후 확인 시간(5분)이 지난 작업 (409). 낡은 값으로 실행하지 않도록 다시 제안받아야 함 */
public class ActionExpiredException extends BusinessException {

    public ActionExpiredException(UUID actionId) {
        super(
                ErrorCode.ACTION_EXPIRED,
                "확인 시간이 지났습니다. 다시 요청해 주세요.",
                Map.of("actionId", actionId.toString()));
    }
}
