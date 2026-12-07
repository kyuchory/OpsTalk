package com.opstalk.order.domain.exception;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.util.Map;

public class CustomerNotFoundException extends BusinessException {

    public CustomerNotFoundException(long customerId) {
        super(
                ErrorCode.CUSTOMER_NOT_FOUND,
                "거래처 %d을(를) 찾을 수 없습니다.".formatted(customerId),
                Map.of("customerId", customerId));
    }
}
