package com.opstalk.agent.action;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.util.Map;
import java.util.UUID;

/** 이미 확인·거절됐거나 실행 중인 작업 (409). 더블클릭·탭 두 개에서 두 번째 요청 */
public class ActionAlreadyHandledException extends BusinessException {

    public ActionAlreadyHandledException(UUID actionId) {
        super(
                ErrorCode.ACTION_ALREADY_HANDLED,
                "이미 처리된 확인 작업입니다.",
                Map.of("actionId", actionId.toString()));
    }
}
