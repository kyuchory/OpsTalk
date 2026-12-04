package com.opstalk.common.event.payload;

/**
 * OrderRetryRequested 페이로드 (order-events). 계약: docs/04 4장 OrderRetryRequested
 *
 * <p>retryCount: 이번 요청을 포함한 재처리 횟수
 */
public record OrderRetryRequestedPayload(long orderId, String sku, int quantity, int retryCount) {}
