package com.opstalk.order.application.view;

import com.opstalk.common.event.type.OrderStatus;

/** 취소 결과. 취소 직전 상태를 함께 돌려줍니다 (docs/06 3장) */
public record OrderCancelView(long orderId, OrderStatus status, OrderStatus previousStatus) {}
