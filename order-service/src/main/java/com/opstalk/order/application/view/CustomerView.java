package com.opstalk.order.application.view;

import com.opstalk.common.event.type.CustomerGrade;
import com.opstalk.order.domain.Customer;

/** 거래처 조회 결과 */
public record CustomerView(long customerId, String name, CustomerGrade grade) {

    public static CustomerView from(Customer customer) {
        return new CustomerView(customer.getCustomerId(), customer.getName(), customer.getGrade());
    }
}
