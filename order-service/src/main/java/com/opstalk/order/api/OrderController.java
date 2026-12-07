package com.opstalk.order.api;

import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.web.PageResponse;
import com.opstalk.order.api.response.OrderResponse;
import com.opstalk.order.application.OrderQueryService;
import com.opstalk.order.application.view.OrderView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 주문 API (docs/06 3장). 등록·출고·취소·재처리는 07b·12 에서 추가합니다. */
@RestController
@RequestMapping("/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderQueryService orderQueryService;

    @GetMapping("/{orderId}")
    public OrderResponse get(@PathVariable long orderId) {
        return OrderResponse.from(orderQueryService.getOrder(orderId));
    }

    /** 원본 목록·다건 조회. 조건은 모두 선택이며 함께 주면 AND */
    @GetMapping
    public PageResponse<OrderResponse> search(
            @RequestParam(required = false) @Size(max = PageResponse.MAX_SIZE) List<Long> ids,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) String sku,
            @RequestParam(required = false) Long customerId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(PageResponse.MAX_SIZE) int size) {
        Page<OrderView> result =
                orderQueryService.searchOrders(ids, status, sku, customerId, page, size);
        return PageResponse.of(
                result.getContent(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                OrderResponse::from);
    }
}
