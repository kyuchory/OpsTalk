package com.opstalk.order.application;

import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.order.application.view.OrderView;
import com.opstalk.order.domain.exception.OrderNotFoundException;
import com.opstalk.order.infra.OrderRepository;
import com.opstalk.order.infra.OrderSearchCondition;
import com.opstalk.order.infra.OrderSpecifications;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OrderQueryService {

    /** 최신 주문부터 */
    private static final Sort NEWEST_FIRST =
            Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("orderId"));

    private final OrderRepository orders;

    public OrderView getOrder(long orderId) {
        return orders.findById(orderId)
                .map(OrderView::from)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
    }

    /**
     * 원본 목록. 조건은 모두 선택(null 이면 거르지 않음)이고 함께 주면 AND. 넓은 목록·집계는 readModel 조회 API 를 씁니다 (docs/06 3장).
     */
    public Page<OrderView> searchOrders(
            List<Long> ids, OrderStatus status, String sku, Long customerId, int page, int size) {
        OrderSearchCondition condition = new OrderSearchCondition(ids, status, sku, customerId);
        return orders.findAll(
                        OrderSpecifications.matching(condition),
                        PageRequest.of(page, size, NEWEST_FIRST))
                .map(OrderView::from);
    }
}
