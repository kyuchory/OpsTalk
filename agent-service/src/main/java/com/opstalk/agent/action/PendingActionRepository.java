package com.opstalk.agent.action;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PendingActionRepository extends JpaRepository<PendingAction, UUID> {

    /** 확인 시간이 지난 PROPOSED (idx_action_status_expires) */
    @Query(
            "select a.actionId from PendingAction a"
                    + " where a.status = com.opstalk.agent.action.ActionStatus.PROPOSED"
                    + " and a.expiresAt < :now")
    List<UUID> findOverdueIds(@Param("now") Instant now);

    /** {@code staleBefore} 이전에 실행을 시작해 아직 EXECUTING 인 작업 */
    @Query(
            "select a.actionId from PendingAction a"
                    + " where a.status = com.opstalk.agent.action.ActionStatus.EXECUTING"
                    + " and a.confirmedAt < :staleBefore")
    List<UUID> findExecutingIdsBefore(@Param("staleBefore") Instant staleBefore);
}
