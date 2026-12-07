package com.opstalk.order.domain.exception;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.util.Map;

public class OrderNotFoundException extends BusinessException {

    public OrderNotFoundException(long orderId) {
        super(
                ErrorCode.ORDER_NOT_FOUND,
                "주문 %d을(를) 찾을 수 없습니다.".formatted(orderId),
                Map.of("orderId", orderId));
    }
}
