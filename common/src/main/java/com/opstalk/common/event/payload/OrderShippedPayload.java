package com.opstalk.common.event.payload;

/** OrderShipped 페이로드 (order-events). 계약: docs/04 4장 OrderShipped */
public record OrderShippedPayload(long orderId, String customerName, String sku, int quantity) {}
