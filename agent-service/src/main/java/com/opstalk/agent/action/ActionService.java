package com.opstalk.agent.action;

import com.opstalk.agent.config.ActionProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 확인 카드 조회·확인·거절·실패 재시도 (docs/06 6장, docs/07 5장).
 *
 * <p>확인은 3단계입니다. <b>DB 잠금을 잡은 채 다른 서비스를 호출하지 않습니다.</b>
 *
 * <ol>
 *   <li>선점 (짧은 트랜잭션): PROPOSED → EXECUTING. 버전 충돌이면 두 번째 클릭 → 409
 *   <li>실행 (트랜잭션 밖): {@link ActionExecutor} 가 항목별 서비스 호출 (멱등성 키 {@code actionId:itemNo})
 *   <li>결과 기록 (짧은 트랜잭션): 항목 결과 + DONE·PARTIAL·FAILED
 * </ol>
 *
 * <p>1·3단계는 <b>새 트랜잭션</b>(REQUIRES_NEW)으로 엽니다. 컨트롤러의 멱등성 처리({@code IdempotencyExecutor})가 바깥에 트랜잭션을
 * 열어 두므로, 같이 묶이면 EXECUTING 이 끝까지 커밋되지 않아 선점이 다른 요청에 보이지 않기 때문입니다.
 */
@Slf4j
@Service
public class ActionService {

    private final PendingActionRepository actions;
    private final ActionExecutor executor;
    private final FollowUpProposer followUps;
    private final ActionProperties properties;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final MeterRegistry meterRegistry;

    public ActionService(
            PendingActionRepository actions,
            ActionExecutor executor,
            FollowUpProposer followUps,
            ActionProperties properties,
            Clock clock,
            PlatformTransactionManager transactionManager,
            MeterRegistry meterRegistry) {
        this.actions = actions;
        this.executor = executor;
        this.followUps = followUps;
        this.properties = properties;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.meterRegistry = meterRegistry;
    }

    /** 카드 최신 상태. 본인 것만 (403) */
    public ActionCard get(UUID actionId, long operatorId) {
        return tx.execute(
                s -> {
                    PendingAction a = find(actionId);
                    a.checkOwner(operatorId);
                    return a.toCard();
                });
    }

    /**
     * 대화 기록에 붙일 카드들의 최신 상태 (대화 기록 API). 대화 소유자 검사를 거친 뒤 부르므로 여기서는 운영자를 검사하지 않습니다.
     *
     * @return actionId → 카드. 없는 ID 는 빠짐
     */
    public Map<UUID, ActionCard> cards(Collection<UUID> actionIds) {
        if (actionIds.isEmpty()) {
            return Map.of();
        }
        return tx.execute(
                s ->
                        actions.findAllById(Set.copyOf(actionIds)).stream()
                                .collect(
                                        Collectors.toMap(
                                                PendingAction::getActionId,
                                                PendingAction::toCard)));
    }

    /**
     * 확인 후 실행.
     *
     * @param selectedItemNos 체크된 항목. null 이면 전부
     * @throws ActionForbiddenException 다른 운영자의 작업
     * @throws ActionAlreadyHandledException 이미 확인·거절·실행 중 (동시 확인의 두 번째 포함)
     * @throws ActionExpiredException 제안 후 확인 시간 경과 (작업은 EXPIRED 로 남음)
     */
    public ActionResult confirm(
            UUID actionId, long operatorId, Collection<Integer> selectedItemNos) {
        ExecutionPlan plan =
                claim(
                        actionId,
                        a -> {
                            a.checkOwner(operatorId);
                            if (a.expireIfOverdue(clock.instant())) {
                                return null; // 만료 상태는 커밋하고 409
                            }
                            return a.startExecution(operatorId, selectedItemNos, clock.instant());
                        });
        if (plan == null) {
            throw new ActionExpiredException(actionId);
        }
        log.info(
                "확인 작업 실행 actionId={} type={} items={} operatorId={}",
                actionId,
                plan.actionType(),
                plan.items().size(),
                operatorId);
        return withFollowUp(plan, executeAndRecord(plan));
    }

    /** 실패 항목만 다시 실행 (PARTIAL·FAILED). 같은 멱등성 키라 실제로는 성공했던 항목도 두 번 처리되지 않음 */
    public ActionResult retryFailed(UUID actionId, long operatorId) {
        ExecutionPlan plan = claim(actionId, a -> a.restartFailed(operatorId, clock.instant()));
        log.info(
                "확인 작업 실패 항목 재시도 actionId={} items={} operatorId={}",
                actionId,
                plan.items().size(),
                operatorId);
        return withFollowUp(plan, executeAndRecord(plan));
    }

    /** 거절. 만료된 작업이면 EXPIRED 로 남기고 409 */
    public ActionStatus reject(UUID actionId, long operatorId) {
        boolean expired =
                claim(
                        actionId,
                        a -> {
                            a.checkOwner(operatorId);
                            if (a.expireIfOverdue(clock.instant())) {
                                return true;
                            }
                            a.reject(operatorId, clock.instant());
                            return false;
                        });
        if (expired) {
            throw new ActionExpiredException(actionId);
        }
        log.info("확인 작업 거절 actionId={} operatorId={}", actionId, operatorId);
        return ActionStatus.REJECTED;
    }

    /**
     * 확인 시간이 지난 PROPOSED 작업을 EXPIRED 로 (정리 스케줄러). 확인·거절 시점에도 검사하므로 이 정리는 카드 상태 표시용입니다.
     *
     * @return 만료시킨 수
     */
    public int expireOverdue() {
        Instant now = clock.instant();
        List<UUID> overdue = actions.findOverdueIds(now);
        int expired = 0;
        for (UUID id : overdue) {
            try {
                Boolean changed =
                        tx.execute(
                                s ->
                                        actions.findById(id)
                                                .map(a -> a.expireIfOverdue(now))
                                                .orElse(false));
                if (Boolean.TRUE.equals(changed)) {
                    expired++;
                }
            } catch (ObjectOptimisticLockingFailureException e) {
                // 그사이 운영자가 확인·거절함: 그쪽 결과가 맞음
            }
        }
        if (expired > 0) {
            log.info("확인 작업 만료 {}건", expired);
        }
        return expired;
    }

    /**
     * 실행 중 서버가 죽어 EXECUTING 에 남은 작업을 같은 멱등성 키로 다시 실행해 마무리합니다 (docs/07 5장). 정상 실행은 항목당 연결 대기 + 응답 대기
     * 안에 끝나므로, {@code agent.action.stuck-after} 보다 오래된 EXECUTING 만 잔류로 봅니다.
     *
     * @return 복구한 수
     */
    public int recoverStuck() {
        Instant now = clock.instant();
        Instant staleBefore = now.minus(properties.stuckAfter());
        int recovered = 0;
        for (UUID id : actions.findExecutingIdsBefore(staleBefore)) {
            ExecutionPlan plan;
            try {
                plan =
                        tx.execute(
                                s ->
                                        actions.findById(id)
                                                .map(a -> a.claimForRecovery(staleBefore, now))
                                                .orElse(null));
            } catch (ObjectOptimisticLockingFailureException e) {
                continue; // 다른 곳에서 먼저 가져감
            }
            if (plan == null) {
                continue;
            }
            log.warn("EXECUTING 잔류 작업 복구 actionId={} items={}", id, plan.items().size());
            executeAndRecord(plan);
            recovered++;
        }
        return recovered;
    }

    /** 2·3단계. 걸린 시간은 {@code opstalk.action.execution} (태그: 작업 종류, 결과 상태, docs/11 9장) */
    private ActionResult executeAndRecord(ExecutionPlan plan) {
        Timer.Sample sample = Timer.start(meterRegistry);
        List<ItemResult> results = executor.execute(plan);
        ActionResult result =
                tx.execute(
                        s -> {
                            PendingAction a = find(plan.actionId());
                            a.finish(results);
                            return a.toResult();
                        });
        sample.stop(executionTimer(plan.actionType(), result.status()));
        log.info("확인 작업 완료 actionId={} status={}", plan.actionId(), result.status());
        return result;
    }

    /** 입고가 끝났으면 보류 주문 재처리 카드를 붙임 (26). 잔류 복구에는 응답받을 화면이 없어 붙이지 않음 */
    private ActionResult withFollowUp(ExecutionPlan plan, ActionResult result) {
        return result.withFollowUp(followUps.propose(plan, result));
    }

    /** 1단계: 짧은 새 트랜잭션에서 상태를 바꾸고 커밋. 버전 충돌이면 다른 요청이 먼저 바꾼 것 */
    private <T> T claim(UUID actionId, Function<PendingAction, T> change) {
        try {
            return tx.execute(s -> change.apply(find(actionId)));
        } catch (ObjectOptimisticLockingFailureException e) {
            throw new ActionAlreadyHandledException(actionId);
        }
    }

    private Timer executionTimer(ActionType type, ActionStatus status) {
        return Timer.builder("opstalk.action.execution")
                .description("확인 카드 실행: 서비스 호출부터 결과 저장까지")
                .tag("type", type.name())
                .tag("status", String.valueOf(status))
                .publishPercentileHistogram()
                .register(meterRegistry);
    }

    private PendingAction find(UUID actionId) {
        return actions.findById(actionId).orElseThrow(() -> new ActionNotFoundException(actionId));
    }
}
