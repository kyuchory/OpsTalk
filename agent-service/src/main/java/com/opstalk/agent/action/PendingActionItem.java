package com.opstalk.agent.action;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 확인 카드의 항목 한 줄 (작업 1 : 항목 N). 운영자가 체크 해제하면 실행하지 않음 */
@Entity
@Table(name = "pending_action_item")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PendingActionItem {

    @EmbeddedId private Id id;

    @MapsId("actionId")
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "action_id")
    private PendingAction action;

    @JdbcTypeCode(SqlTypes.JSON)
    private ItemParams params;

    private String displayText;

    private String warning;

    private boolean selected;

    @Enumerated(EnumType.STRING)
    private ItemStatus status;

    private String resultRef;

    private String errorCode;

    private String errorMessage;

    PendingActionItem(
            PendingAction action,
            int itemNo,
            ItemParams params,
            String displayText,
            String warning) {
        this.id = new Id(null, itemNo);
        this.action = action;
        this.params = params;
        this.displayText = displayText;
        this.warning = warning;
        this.selected = true;
        this.status = ItemStatus.WAITING;
    }

    public int getItemNo() {
        return id.itemNo;
    }

    ActionItem toActionItem() {
        return new ActionItem(
                id.itemNo,
                displayText,
                warning,
                selected,
                status,
                resultRef,
                errorCode,
                errorMessage);
    }

    /** 실행 대상: 체크됐고 아직 성공하지 않은 항목. FAILED 는 재시도·복구 때 같은 멱등성 키로 다시 실행 */
    boolean isRunnable() {
        return selected && (status == ItemStatus.WAITING || status == ItemStatus.FAILED);
    }

    /** 운영자가 체크 해제 → 실행하지 않음 */
    void skip() {
        this.selected = false;
        this.status = ItemStatus.SKIPPED;
    }

    /** 실행 결과 기록. 성공하면 이전 실패 사유를 지움 */
    void record(ItemResult result) {
        this.status = result.status();
        this.resultRef = result.resultRef();
        this.errorCode = result.errorCode();
        this.errorMessage = result.errorMessage();
    }

    ActionResult.Item toResultItem() {
        return new ActionResult.Item(id.itemNo, status, resultRef, errorCode, errorMessage);
    }

    /** 복합 키 (action_id, item_no) */
    @Embeddable
    @Getter
    @EqualsAndHashCode
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Id implements Serializable {

        private UUID actionId;

        private int itemNo;

        Id(UUID actionId, int itemNo) {
            this.actionId = actionId;
            this.itemNo = itemNo;
        }
    }
}
