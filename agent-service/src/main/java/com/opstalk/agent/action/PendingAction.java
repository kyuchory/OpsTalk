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
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 확인 작업 = AI 제안 1건 = 확인 카드 1장 (docs/02 agent_svc, docs/08 7장).
 *
 * <p>LLM 은 이 작업을 만들기만 하고, 운영자가 확인해야 실행됩니다. 확인·실행 상태 전이는 22b 에서 추가합니다.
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

    private Long confirmedBy;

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
}
