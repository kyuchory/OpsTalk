package com.opstalk.order.api.request;

import jakarta.validation.constraints.Size;

/** POST /orders/{id}/cancel 요청 (docs/06 3장). 본문은 선택 */
public record CancelOrderRequest(@Size(max = 200) String memo) {

    /** 본문 없이 온 요청. 멱등성 비교값을 항상 같은 모양으로 맞추기 위해 씀 */
    public static final CancelOrderRequest EMPTY = new CancelOrderRequest(null);
}
