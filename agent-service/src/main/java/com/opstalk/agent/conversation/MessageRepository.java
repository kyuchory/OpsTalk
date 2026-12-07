package com.opstalk.agent.conversation;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MessageRepository extends JpaRepository<Message, Long> {

    /** 화면 복원용 전체 기록 (오래된 순) */
    List<Message> findByConversationIdAndRoleInOrderByIdAsc(
            UUID conversationId, Collection<MessageRole> roles);

    /** LLM 에 보낼 최근 기록 (최신 순으로 가져와 호출한 쪽에서 뒤집음) */
    @Query(
            "SELECT m FROM Message m WHERE m.conversationId = :conversationId"
                    + " AND m.role IN :roles ORDER BY m.id DESC")
    List<Message> findRecent(
            @Param("conversationId") UUID conversationId,
            @Param("roles") Collection<MessageRole> roles,
            Pageable pageable);
}
