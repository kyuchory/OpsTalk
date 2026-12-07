package com.opstalk.agent.api;

import com.opstalk.agent.action.ActionCard;
import com.opstalk.agent.conversation.Message;
import com.opstalk.agent.conversation.MessageRole;

/**
 * 대화 기록 한 줄 (docs/06 6장).
 *
 * @param action 이 답변에서 만든 확인 카드. TODO(사람1, feat/22): action_id 로 카드 조회해 채우기
 */
public record ChatMessageResponse(long id, MessageRole role, String text, ActionCard action) {

    static ChatMessageResponse from(Message m) {
        return new ChatMessageResponse(m.getId(), m.getRole(), m.text(), null);
    }
}
