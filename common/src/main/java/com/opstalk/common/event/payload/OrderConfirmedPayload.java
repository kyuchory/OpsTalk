package com.opstalk.common.event.payload;

/** OrderConfirmed 페이로드 (order-events). 계약: docs/04 4장 OrderConfirmed */
public record OrderConfirmedPayload(long orderId, String customerName, String sku, int quantity) {}
