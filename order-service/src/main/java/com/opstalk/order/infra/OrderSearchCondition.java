package com.opstalk.order.infra;

import com.opstalk.common.event.type.OrderStatus;
import java.util.List;

/**
 * 주문 원본 목록 조건 (docs/06 3장 GET /orders). 값이 없는 조건(null·빈 목록)은 거르지 않습니다.
 *
 * @param ids 에이전트가 제안 직전 대상 주문의 원본 상태를 확인할 때 씀
 */
public record OrderSearchCondition(
        List<Long> ids, OrderStatus status, String sku, Long customerId) {}
