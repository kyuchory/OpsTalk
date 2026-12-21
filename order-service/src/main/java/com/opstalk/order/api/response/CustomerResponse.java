package com.opstalk.order.api.response;

import com.opstalk.common.event.type.CustomerGrade;
import com.opstalk.order.application.view.CustomerView;

/** 거래처 응답 (docs/06 3장) */
public record CustomerResponse(long customerId, String name, CustomerGrade grade) {

    public static CustomerResponse from(CustomerView v) {
        return new CustomerResponse(v.customerId(), v.name(), v.grade());
    }
}
