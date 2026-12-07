package com.opstalk.order.application;

import com.opstalk.order.application.view.CustomerView;
import com.opstalk.order.domain.exception.CustomerNotFoundException;
import com.opstalk.order.infra.CustomerRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CustomerQueryService {

    /** 검색 결과 최대 개수 */
    static final int SEARCH_LIMIT = 20;

    private final CustomerRepository customers;

    public CustomerView getCustomer(long customerId) {
        return customers
                .findById(customerId)
                .map(CustomerView::from)
                .orElseThrow(() -> new CustomerNotFoundException(customerId));
    }

    /** 이름 부분 일치. 검색어가 비면 전체(최대 {@value #SEARCH_LIMIT}개) */
    public List<CustomerView> searchCustomers(String name) {
        return customers
                .searchByName(name == null ? "" : name.strip(), PageRequest.of(0, SEARCH_LIMIT))
                .stream()
                .map(CustomerView::from)
                .toList();
    }
}
