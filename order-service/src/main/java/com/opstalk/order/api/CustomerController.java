package com.opstalk.order.api;

import com.opstalk.order.api.response.CustomerResponse;
import com.opstalk.order.application.CustomerQueryService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 거래처 API (docs/06 3장). 조회만 있습니다 (거래처는 시드로 등록). */
@RestController
@RequestMapping("/customers")
@RequiredArgsConstructor
public class CustomerController {

    private final CustomerQueryService customerQueryService;

    /** 이름 부분 일치. 목록 응답이 아니라 배열입니다 (docs/06 3장). */
    @GetMapping
    public List<CustomerResponse> search(@RequestParam(required = false) String name) {
        return customerQueryService.searchCustomers(name).stream()
                .map(CustomerResponse::from)
                .toList();
    }

    @GetMapping("/{customerId}")
    public CustomerResponse get(@PathVariable long customerId) {
        return CustomerResponse.from(customerQueryService.getCustomer(customerId));
    }
}
