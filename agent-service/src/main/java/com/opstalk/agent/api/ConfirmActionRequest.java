package com.opstalk.agent.api;

import java.util.List;

/**
 * POST /agent/actions/{id}/confirm 요청 (docs/06 6장). 본문은 선택.
 *
 * @param selectedItemNos 체크된 항목 번호. 생략(null)하면 카드 항목 전부
 */
public record ConfirmActionRequest(List<Integer> selectedItemNos) {

    /** 본문 없이 온 요청. 멱등성 비교값을 항상 같은 모양으로 맞추기 위해 씀 */
    public static final ConfirmActionRequest ALL = new ConfirmActionRequest(null);
}
