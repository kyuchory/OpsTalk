package com.opstalk.agent.action;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 확인 작업 정리 (docs/03 확인 작업 상태 전이, docs/07 5장). 주기는 {@code agent.action.sweep-interval}.
 *
 * <ul>
 *   <li>확인 시간이 지난 PROPOSED → EXPIRED (카드 상태 표시용. 확인·거절 시점에도 검사함)
 *   <li>{@code agent.action.stuck-after} 보다 오래 EXECUTING 인 작업 → 같은 멱등성 키로 다시 실행해 마무리
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PendingActionScheduler {

    private final ActionService actionService;

    @Scheduled(
            initialDelayString = "${agent.action.sweep-interval:PT1M}",
            fixedDelayString = "${agent.action.sweep-interval:PT1M}")
    public void sweep() {
        try {
            actionService.expireOverdue();
        } catch (Exception e) {
            log.error("확인 작업 만료 정리 실패", e);
        }
        try {
            actionService.recoverStuck();
        } catch (Exception e) {
            log.error("EXECUTING 잔류 작업 복구 실패", e);
        }
    }
}
