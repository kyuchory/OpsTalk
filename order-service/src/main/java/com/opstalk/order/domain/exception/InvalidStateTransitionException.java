package com.opstalk.order.domain.exception;

import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import com.opstalk.order.domain.OrderAction;
import java.util.LinkedHashMap;
import java.util.Map;

/** 운영자 요청이 주문 상태 전이 규칙(docs/03 1장)에 맞지 않음 → 409 INVALID_ORDER_STATE */
public class InvalidStateTransitionException extends BusinessException {

    public InvalidStateTransitionException(Long orderId, OrderStatus current, OrderAction action) {
        super(
                ErrorCode.INVALID_ORDER_STATE,
                "주문 %d은(는) %s 상태라 %s 할 수 없습니다.".formatted(orderId, current, action),
                details(orderId, current, action));
    }

    // 저장 전 주문(orderId 없음)도 다룰 수 있게 null 을 허용하는 맵 사용 (Map.of 는 null 불가)
    private static Map<String, Object> details(
            Long orderId, OrderStatus current, OrderAction action) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("orderId", orderId);
        details.put("currentStatus", current);
        details.put("action", action);
        return details;
    }
}
