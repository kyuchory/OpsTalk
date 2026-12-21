package com.opstalk.common.event.payload;

import com.opstalk.common.event.type.CancelReason;
import com.opstalk.common.event.type.OrderStatus;

/**
 * OrderCancelled 페이로드 (order-events). 계약: docs/04 4장 OrderCancelled
 *
 * <p>previousStatus: 취소 직전 상태(PENDING·STOCK_SHORT·CONFIRMED). 재고 서비스가 해제 여부 판단에 사용
 */
public record OrderCancelledPayload(
        long orderId,
        String customerName,
        String sku,
        int quantity,
        OrderStatus previousStatus,
        CancelReason reason) {}
