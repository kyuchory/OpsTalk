package com.opstalk.agent.action;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 확인 작업 = AI 제안 1건 = 확인 카드 1장 (docs/02 agent_svc, docs/08 7장).
 *
 * <p>LLM 은 이 작업을 만들기만 하고, 운영자가 확인해야 실행됩니다. 상태 전이는 docs/03 확인 작업 상태 전이:
 *
 * <pre>
 * PROPOSED ─확인→ EXECUTING ─결과→ DONE | PARTIAL | FAILED
 *          ─거절→ REJECTED          PARTIAL·FAILED ─실패 재시도→ EXECUTING
 *          ─5분→  EXPIRED
 * </pre>
 *
 * <p>전이마다 {@code @Version} 이 올라가므로, 같은 작업을 동시에 확인하면 한쪽만 커밋됩니다 (docs/07 5장).
 */
@Entity
@Table(name = "pending_action")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PendingAction {

    @Id private UUID actionId;

    private UUID conversationId;

    /** 제안받은 운영자. 본인만 확인할 수 있음 */
    private Long operatorId;

    @Enumerated(EnumType.STRING)
    private ActionType actionType;

    /** 카드 제목 (무엇을 승인했는지 기록) */
    private String preview;

    @Enumerated(EnumType.STRING)
    private ActionStatus status;

    /** 낙관적 락 (docs/07 5장). null 이면 새 엔티티로 보고 INSERT */
    @Version private Integer version;

    private Instant expiresAt;

    /** 확인·거절한 운영자 */
    private Long confirmedBy;

    /** 마지막으로 실행을 확인한 시각 (확인, 실패 재시도). 거절이면 거절 시각. EXECUTING 잔류 판단 기준 */
    private Instant confirmedAt;

    private Instant createdAt;

    /** 정책 근거 (RAG 출처). 없으면 빈 목록 */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private List<Basis> basis = new ArrayList<>();

    @OneToMany(mappedBy = "action", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id.itemNo")
    private List<PendingActionItem> items = new ArrayList<>();

    /** 항목 하나의 제안 내용 */
    public record Line(ItemParams params, String displayText, String warning) {}

    /** PROPOSED 로 새 작업을 만듭니다. 시각은 DB(TIMESTAMPTZ)에 맞춰 마이크로초로 자릅니다 */
    public static PendingAction propose(
            UUID conversationId,
            long operatorId,
            ActionType actionType,
            String preview,
            List<Line> lines,
            List<Basis> basis,
            Instant now,
            Duration ttl) {
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("항목이 없는 확인 작업은 만들 수 없습니다.");
        }
        PendingAction a = new PendingAction();
        a.actionId = UUID.randomUUID();
        a.conversationId = conversationId;
        a.operatorId = operatorId;
        a.actionType = actionType;
        a.preview = preview;
        a.status = ActionStatus.PROPOSED;
        Instant created = now.truncatedTo(ChronoUnit.MICROS);
        a.createdAt = created;
        a.expiresAt = created.plus(ttl);
        a.basis = basis == null ? new ArrayList<>() : new ArrayList<>(basis);
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            a.items.add(
                    new PendingActionItem(
                            a, i + 1, line.params(), line.displayText(), line.warning()));
        }
        return a;
    }

    /** 화면에 보내는 카드 (docs/06 6장) */
    public ActionCard toCard() {
        return new ActionCard(
                actionId,
                actionType,
                preview,
                status,
                expiresAt,
                items.stream().map(PendingActionItem::toActionItem).toList(),
                List.copyOf(basis));
    }

    // ---- 상태 전이 (22b) ----

    /** 본인 작업인지 검사 (조회·확인·거절·재시도 공통) */
    public void checkOwner(long operatorId) {
        if (this.operatorId != operatorId) {
            throw new ActionForbiddenException(actionId);
        }
    }

    /**
     * 확인 시간이 지났으면 EXPIRED 로 바꿉니다 (확인·거절 시점 검사, 정리 스케줄러).
     *
     * @return 이번에 만료시켰으면 true
     */
    public boolean expireIfOverdue(Instant now) {
        if (status == ActionStatus.PROPOSED && now.isAfter(expiresAt)) {
            status = ActionStatus.EXPIRED;
            return true;
        }
        return false;
    }

    /**
     * 확인 1단계: PROPOSED → EXECUTING 선점. 만료 검사는 먼저 {@link #expireIfOverdue} 로 (만료 상태를 커밋해야 하므로).
     *
     * @param selectedItemNos 체크된 항목. null 이면 전부. 빠진 항목은 SKIPPED
     */
    public ExecutionPlan startExecution(
            long operatorId, Collection<Integer> selectedItemNos, Instant now) {
        checkOwner(operatorId);
        requireStatus(ActionStatus.PROPOSED);
        applySelection(selectedItemNos);
        status = ActionStatus.EXECUTING;
        confirmedBy = operatorId;
        confirmedAt = now.truncatedTo(ChronoUnit.MICROS);
        return plan();
    }

    /** 실패 항목 재시도: PARTIAL·FAILED → EXECUTING. FAILED 항목만 다시 실행 (docs/03) */
    public ExecutionPlan restartFailed(long operatorId, Instant now) {
        checkOwner(operatorId);
        requireStatus(ActionStatus.PARTIAL, ActionStatus.FAILED);
        status = ActionStatus.EXECUTING;
        confirmedBy = operatorId;
        confirmedAt = now.truncatedTo(ChronoUnit.MICROS);
        return plan();
    }

    /**
     * EXECUTING 잔류 복구: 실행 중 서버가 죽어 {@code staleBefore} 이전부터 EXECUTING 인 작업을 다시 실행할 차례로 가져갑니다. 시각을
     * 갱신해 버전을 올리므로, 같은 작업을 두 곳에서 복구하면 한쪽만 커밋됩니다.
     *
     * @return 복구할 실행 계획. 이미 끝났거나 아직 실행 중일 수 있으면 null
     */
    public ExecutionPlan claimForRecovery(Instant staleBefore, Instant now) {
        if (status != ActionStatus.EXECUTING
                || confirmedAt == null
                || !confirmedAt.isBefore(staleBefore)) {
            return null;
        }
        confirmedAt = now.truncatedTo(ChronoUnit.MICROS);
        return plan();
    }

    /** 확인 3단계: 항목 결과를 기록하고 최종 상태를 정합니다 */
    public void finish(List<ItemResult> results) {
        requireStatus(ActionStatus.EXECUTING);
        Map<Integer, PendingActionItem> byNo =
                items.stream()
                        .collect(
                                Collectors.toMap(
                                        PendingActionItem::getItemNo, Function.identity()));
        for (ItemResult result : results) {
            PendingActionItem item = byNo.get(result.itemNo());
            if (item != null) {
                item.record(result);
            }
        }
        List<PendingActionItem> chosen =
                items.stream().filter(i -> i.getStatus() != ItemStatus.SKIPPED).toList();
        long done = chosen.stream().filter(i -> i.getStatus() == ItemStatus.DONE).count();
        if (done == chosen.size()) {
            status = ActionStatus.DONE;
        } else if (done == 0) {
            status = ActionStatus.FAILED;
        } else {
            status = ActionStatus.PARTIAL;
        }
    }

    /** 거절: PROPOSED → REJECTED. 만료 검사는 먼저 {@link #expireIfOverdue} 로 */
    public void reject(long operatorId, Instant now) {
        checkOwner(operatorId);
        requireStatus(ActionStatus.PROPOSED);
        status = ActionStatus.REJECTED;
        confirmedBy = operatorId;
        confirmedAt = now.truncatedTo(ChronoUnit.MICROS);
    }

    /** confirm·retry-failed 응답 */
    public ActionResult toResult() {
        return new ActionResult(
                actionId, status, items.stream().map(PendingActionItem::toResultItem).toList());
    }

    private void applySelection(Collection<Integer> selectedItemNos) {
        if (selectedItemNos == null) {
            return;
        }
        Set<Integer> chosen = Set.copyOf(selectedItemNos);
        if (chosen.isEmpty()) {
            throw new InvalidSelectionException("실행할 항목을 하나 이상 선택해야 합니다.");
        }
        Set<Integer> known =
                items.stream().map(PendingActionItem::getItemNo).collect(Collectors.toSet());
        if (!known.containsAll(chosen)) {
            throw new InvalidSelectionException("카드에 없는 항목 번호가 있습니다: " + chosen);
        }
        items.stream()
                .filter(i -> !chosen.contains(i.getItemNo()))
                .forEach(PendingActionItem::skip);
    }

    /** 체크됐고 아직 성공하지 않은 항목 (WAITING·FAILED) */
    private ExecutionPlan plan() {
        List<ItemRun> runs =
                items.stream()
                        .filter(PendingActionItem::isRunnable)
                        .map(i -> new ItemRun(i.getItemNo(), i.getParams()))
                        .toList();
        return new ExecutionPlan(actionId, actionType, confirmedBy, runs);
    }

    private void requireStatus(ActionStatus... allowed) {
        for (ActionStatus s : allowed) {
            if (status == s) {
                return;
            }
        }
        throw new ActionAlreadyHandledException(actionId);
    }
}
