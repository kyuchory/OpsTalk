package com.opstalk.agent.action;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 확인 카드의 항목 하나 (주문 1건 등).
 *
 * @param displayText 예: "OO상사 · 주문 1023 · A-100 30개"
 * @param warning 예: "가용 3개 → 보류될 수 있음". 없으면 null (JSON 에 null 로 포함)
 * @param resultRef 실행 성공 시 결과 ID (예: 주문 ID). 실행 전에는 JSON 에서 빠짐
 * @param errorCode 실행 실패 시 ErrorCode 이름. 실행 전에는 JSON 에서 빠짐
 */
public record ActionItem(
        int itemNo,
        String displayText,
        String warning,
        boolean selected,
        ItemStatus status,
        @JsonInclude(JsonInclude.Include.NON_NULL) String resultRef,
        @JsonInclude(JsonInclude.Include.NON_NULL) String errorCode,
        @JsonInclude(JsonInclude.Include.NON_NULL) String errorMessage) {

    /** 제안 직후 (실행 전) 항목 */
    public static ActionItem waiting(int itemNo, String displayText, String warning) {
        return new ActionItem(
                itemNo, displayText, warning, true, ItemStatus.WAITING, null, null, null);
    }
}
