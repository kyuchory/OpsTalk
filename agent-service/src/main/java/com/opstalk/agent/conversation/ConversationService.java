package com.opstalk.agent.conversation;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 대화와 메시지 저장 (docs/06 6장). 남의 대화는 없는 것처럼 404 로 응답합니다. */
@Service
@RequiredArgsConstructor
public class ConversationService {

    /** 화면과 LLM 이 보는 기록 (도구·시스템 이벤트 기록은 제외) */
    static final Set<MessageRole> CHAT_ROLES = Set.of(MessageRole.USER, MessageRole.ASSISTANT);

    private final ConversationRepository conversations;
    private final MessageRepository messages;
    private final Clock clock;

    @Transactional
    public Conversation start(long operatorId) {
        return conversations.save(Conversation.start(operatorId, clock.instant()));
    }

    @Transactional(readOnly = true)
    public Page<Conversation> list(long operatorId, int page, int size) {
        return conversations.findByOperatorIdOrderByUpdatedAtDesc(
                operatorId, PageRequest.of(page, size));
    }

    @Transactional(readOnly = true)
    public Conversation requireOwned(UUID conversationId, long operatorId) {
        return conversations
                .findById(conversationId)
                .filter(c -> c.isOwnedBy(operatorId))
                .orElseThrow(() -> new ConversationNotFoundException(conversationId));
    }

    /** 화면 복원용 기록 (오래된 순) */
    @Transactional(readOnly = true)
    public List<Message> history(UUID conversationId, long operatorId) {
        requireOwned(conversationId, operatorId);
        return messages.findByConversationIdAndRoleInOrderByIdAsc(conversationId, CHAT_ROLES);
    }

    /** LLM 에 다시 보낼 최근 기록 limit 개 (오래된 순) */
    @Transactional(readOnly = true)
    public List<Message> recent(UUID conversationId, int limit) {
        List<Message> latestFirst =
                new ArrayList<>(
                        messages.findRecent(conversationId, CHAT_ROLES, PageRequest.of(0, limit)));
        Collections.reverse(latestFirst);
        return latestFirst;
    }

    /**
     * 질문 저장. 같은 clientMessageId 가 이미 있으면 409 (DB UNIQUE 가 판단하므로 동시에 두 번 와도 하나만 저장).
     *
     * @throws DuplicateMessageException 이미 받은 메시지
     */
    @Transactional
    public Message saveQuestion(UUID conversationId, String text, String clientMessageId) {
        try {
            return messages.saveAndFlush(
                    Message.user(conversationId, text, clientMessageId, clock.instant()));
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateMessageException(clientMessageId);
        }
    }

    /** 답변 저장 + 대화 목록 시각·제목 갱신. 저장된 메시지 ID 를 돌려줌 */
    @Transactional
    public long saveAnswer(UUID conversationId, String question, String answer, UUID actionId) {
        Message saved =
                messages.save(Message.assistant(conversationId, answer, actionId, clock.instant()));
        conversations.findById(conversationId).ifPresent(c -> c.touch(question, clock.instant()));
        return saved.getId();
    }

    /**
     * 후속 제안 기록 (docs/08 7.3): 무슨 일이 있었는지(SYSTEM_EVENT) + 카드를 단 AI 안내. 새로고침해도 카드가 대화에 남음. 질문이 없으므로
     * 대화 제목은 그대로, 목록 순서(updatedAt)만 갱신
     *
     * @return 저장된 안내 메시지 ID
     */
    @Transactional
    public long saveFollowUp(UUID conversationId, String event, String answer, UUID actionId) {
        messages.save(Message.systemEvent(conversationId, event, clock.instant()));
        Message saved =
                messages.save(Message.assistant(conversationId, answer, actionId, clock.instant()));
        conversations.findById(conversationId).ifPresent(c -> c.touch(null, clock.instant()));
        return saved.getId();
    }

    /** 답을 못 만든 질문은 지움: 기록에 질문만 남지 않게, 같은 clientMessageId 로 다시 보낼 수 있게 */
    @Transactional
    public void discardQuestion(long messageId) {
        messages.deleteById(messageId);
    }
}
