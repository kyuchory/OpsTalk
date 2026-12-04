package com.opstalk.stock.domain;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.util.Map;

public class ProductNotFoundException extends BusinessException {

    public ProductNotFoundException(String sku) {
        super(
                ErrorCode.PRODUCT_NOT_FOUND,
                "품목 %s을(를) 찾을 수 없습니다.".formatted(sku),
                Map.of("sku", sku));
    }
}
