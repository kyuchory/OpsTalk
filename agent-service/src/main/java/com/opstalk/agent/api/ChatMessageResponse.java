package com.opstalk.agent.api;

import com.opstalk.agent.action.ActionCard;
import com.opstalk.agent.conversation.Message;
import com.opstalk.agent.conversation.MessageRole;

/**
 * 대화 기록 한 줄 (docs/06 6장).
 *
 * @param action 이 답변에서 만든 확인 카드의 <b>최신 상태</b> (실행 결과 포함). 카드가 없는 메시지는 null
 */
public record ChatMessageResponse(long id, MessageRole role, String text, ActionCard action) {

    static ChatMessageResponse from(Message m, ActionCard action) {
        return new ChatMessageResponse(m.getId(), m.getRole(), m.text(), action);
    }
}
