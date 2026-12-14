package com.opstalk.agent.action;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.util.Map;
import java.util.UUID;

/** 없는 확인 작업 (404) */
public class ActionNotFoundException extends BusinessException {

    public ActionNotFoundException(UUID actionId) {
        super(
                ErrorCode.ACTION_NOT_FOUND,
                "확인 작업 " + actionId + "을(를) 찾을 수 없습니다.",
                Map.of("actionId", actionId.toString()));
    }
}
