package com.opstalk.agent.conversation;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 대화 메시지. LLM 에 다시 보낼 기록이자 화면 복원용 (docs/06 6장). */
@Entity
@Table(name = "message")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Message {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private UUID conversationId;

    @Enumerated(EnumType.STRING)
    private MessageRole role;

    @JdbcTypeCode(SqlTypes.JSON)
    private MessageContent content;

    /** 화면이 보낸 메시지 ID (USER 만). DB UNIQUE 로 전송 연타를 막음 */
    private String clientMessageId;

    /** 이 답변에서 만든 확인 카드 (ASSISTANT 만, 22 에서 채움) */
    private UUID actionId;

    private Instant createdAt;

    public static Message user(
            UUID conversationId, String text, String clientMessageId, Instant now) {
        Message m = of(conversationId, MessageRole.USER, text, now);
        m.clientMessageId = clientMessageId;
        return m;
    }

    public static Message assistant(UUID conversationId, String text, UUID actionId, Instant now) {
        Message m = of(conversationId, MessageRole.ASSISTANT, text, now);
        m.actionId = actionId;
        return m;
    }

    /** 시스템이 대화에 넣는 알림 (후속 제안의 "입고 완료, 보류 주문 n건"). 화면·LLM 기록에는 보이지 않음 */
    public static Message systemEvent(UUID conversationId, String text, Instant now) {
        return of(conversationId, MessageRole.SYSTEM_EVENT, text, now);
    }

    private static Message of(UUID conversationId, MessageRole role, String text, Instant now) {
        Message m = new Message();
        m.conversationId = conversationId;
        m.role = role;
        m.content = new MessageContent(text);
        m.createdAt = now;
        return m;
    }

    public String text() {
        return content == null ? "" : content.text();
    }
}
