package com.opstalk.agent.conversation;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.util.Map;
import java.util.UUID;

/** 없는 대화이거나 다른 운영자의 대화 (존재 여부를 알려 주지 않으려고 둘 다 404) */
public class ConversationNotFoundException extends BusinessException {

    public ConversationNotFoundException(UUID conversationId) {
        super(
                ErrorCode.CONVERSATION_NOT_FOUND,
                "대화 " + conversationId + "을(를) 찾을 수 없습니다.",
                Map.of("conversationId", conversationId.toString()));
    }
}
