package com.opstalk.agent.action;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.UUID;

/**
 * confirm·retry-failed 응답 (docs/06 6장, frontend/src/api/types.ts 의 ActionResult). 체크 해제(SKIPPED)
 * 항목까지 전부 담아 화면이 카드 전체를 다시 그릴 수 있게 합니다.
 *
 * <p>"요청 접수"까지의 결과입니다. 재처리·등록 후 확정 여부는 알림 SSE 로 옵니다.
 *
 * <p>{@code followUp}: 입고 후 처리할 수 있는 보류 주문이 있으면 재처리 카드 (26, docs/08 7.3). 없으면 필드를 빼고 보냄
 */
public record ActionResult(
        UUID actionId,
        ActionStatus status,
        List<Item> items,
        @JsonInclude(JsonInclude.Include.NON_NULL) FollowUp followUp) {

    public ActionResult(UUID actionId, ActionStatus status, List<Item> items) {
        this(actionId, status, items, null);
    }

    /** 후속 제안을 붙인 응답 (없으면 그대로) */
    public ActionResult withFollowUp(FollowUp followUp) {
        return followUp == null ? this : new ActionResult(actionId, status, items, followUp);
    }

    public record Item(
            int itemNo,
            ItemStatus status,
            @JsonInclude(JsonInclude.Include.NON_NULL) String resultRef,
            @JsonInclude(JsonInclude.Include.NON_NULL) String errorCode,
            @JsonInclude(JsonInclude.Include.NON_NULL) String errorMessage) {}
}
