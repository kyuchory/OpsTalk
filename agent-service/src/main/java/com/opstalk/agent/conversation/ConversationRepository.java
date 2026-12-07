package com.opstalk.agent.conversation;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ConversationRepository extends JpaRepository<Conversation, UUID> {

    /** 내 대화 목록, 최근에 이야기한 순 */
    Page<Conversation> findByOperatorIdOrderByUpdatedAtDesc(long operatorId, Pageable pageable);
}
