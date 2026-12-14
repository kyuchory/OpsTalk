package com.opstalk.agent.action;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.util.Map;

/** 확인 요청의 {@code selectedItemNos} 가 비었거나 카드에 없는 항목 번호를 담음 (400) */
public class InvalidSelectionException extends BusinessException {

    public InvalidSelectionException(String reason) {
        super(
                ErrorCode.VALIDATION_FAILED,
                reason,
                Map.of("fields", Map.of("selectedItemNos", reason)));
    }
}
