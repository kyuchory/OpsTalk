package com.opstalk.agent.client;

import com.opstalk.common.event.type.OrderStatus;

/**
 * 주문 쓰기 API 응답 중 쓰는 부분 (docs/06 3장). 등록(202)·재처리(202)·출고(200)·취소(200) 모두 {@code orderId}·{@code
 * status} 를 돌려줍니다.
 */
public record OrderCommandResult(long orderId, OrderStatus status) {}
