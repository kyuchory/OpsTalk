package com.opstalk.order.domain.exception;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.util.Map;

/**
 * 다른 작업이 같은 주문을 잡고 있어 잠금 대기(3초)를 넘김 → 409 ORDER_BUSY (docs/06 1.3, docs/07 3장).
 *
 * <p>트랜잭션이 통째로 롤백되어 멱등성 기록도 남지 않으므로, 같은 키로 다시 보내면 처음부터 처리됩니다.
 */
public class OrderBusyException extends BusinessException {

    public OrderBusyException(long orderId, Throwable cause) {
        super(
                ErrorCode.ORDER_BUSY,
                "다른 작업이 주문 %d을(를) 처리하고 있습니다. 잠시 후 다시 시도해 주세요.".formatted(orderId),
                Map.of("orderId", orderId),
                cause);
    }
}
