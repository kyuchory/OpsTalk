package com.opstalk.agent.api;

import com.opstalk.agent.conversation.Conversation;
import java.time.Instant;
import java.util.UUID;

/**
 * @param title 첫 질문 앞부분. 아직 질문이 없으면 null
 * @param updatedAt 마지막 질문 시각 (목록은 이 순서)
 */
public record ConversationResponse(
        UUID conversationId, String title, Instant createdAt, Instant updatedAt) {

    static ConversationResponse from(Conversation c) {
        return new ConversationResponse(
                c.getConversationId(), c.getTitle(), c.getCreatedAt(), c.getUpdatedAt());
    }
}
