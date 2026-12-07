package com.opstalk.agent.conversation;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.domain.Persistable;

/** 운영자 한 명의 대화 (docs/ddl/agent_svc.sql). 다른 운영자의 대화는 볼 수 없습니다. */
@Entity
@Table(name = "conversation")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Conversation implements Persistable<UUID> {

    /** 목록에 보이는 제목 길이 (첫 질문 앞부분) */
    static final int TITLE_LENGTH = 30;

    @Id private UUID conversationId;

    private long operatorId;

    private String title;

    private Instant createdAt;

    private Instant updatedAt;

    @Transient private boolean isNew = true;

    public static Conversation start(long operatorId, Instant now) {
        Conversation c = new Conversation();
        c.conversationId = UUID.randomUUID();
        c.operatorId = operatorId;
        c.createdAt = now;
        c.updatedAt = now;
        return c;
    }

    public boolean isOwnedBy(long operatorId) {
        return this.operatorId == operatorId;
    }

    /** 질문이 오갈 때마다: 목록 정렬 시각을 갱신하고, 제목이 없으면 첫 질문으로 정함 */
    public void touch(String question, Instant now) {
        if (title == null && question != null && !question.isBlank()) {
            String oneLine = question.strip().replaceAll("\\s+", " ");
            title =
                    oneLine.length() <= TITLE_LENGTH
                            ? oneLine
                            : oneLine.substring(0, TITLE_LENGTH) + "…";
        }
        updatedAt = now;
    }

    @Override
    public UUID getId() {
        return conversationId;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostPersist
    @PostLoad
    void markNotNew() {
        isNew = false;
    }
}
