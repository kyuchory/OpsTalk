package com.opstalk.common.event;

/**
 * 재고 변경 직후의 수치 (docs/04 3장). 재고 이벤트에 포함됩니다.
 *
 * <p>재고 이벤트는 키(orderId, sku)가 섞여 순서가 바뀔 수 있으므로, 받는 쪽은 {@code stockVersion} 이 더 큰 것만 반영합니다.
 */
public record Snapshot(int onHand, int reserved, int available, long stockVersion) {

    /** available 은 onHand - reserved 로 계산합니다. */
    public static Snapshot of(int onHand, int reserved, long stockVersion) {
        return new Snapshot(onHand, reserved, onHand - reserved, stockVersion);
    }
}
