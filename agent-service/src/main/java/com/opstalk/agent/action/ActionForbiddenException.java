package com.opstalk.agent.action;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.util.Map;
import java.util.UUID;

/** 다른 운영자에게 제안된 확인 작업 (403, docs/08 10장: 남의 카드 확인 금지) */
public class ActionForbiddenException extends BusinessException {

    public ActionForbiddenException(UUID actionId) {
        super(ErrorCode.FORBIDDEN, "다른 운영자의 확인 작업입니다.", Map.of("actionId", actionId.toString()));
    }
}
