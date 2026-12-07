package com.opstalk.agent.conversation;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.util.Map;

/** 같은 clientMessageId 가 이미 저장됨 (전송 버튼 연타, docs/06 6장). 답변 스트림을 열기 전에 나므로 일반 에러 응답 409 로 나갑니다. */
public class DuplicateMessageException extends BusinessException {

    public DuplicateMessageException(String clientMessageId) {
        super(
                ErrorCode.IDEMPOTENCY_IN_PROGRESS,
                "이미 보낸 메시지입니다. 답변은 대화 기록에서 확인하세요.",
                Map.of("clientMessageId", clientMessageId));
    }
}
