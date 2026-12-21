package com.opstalk.order.infra;

import com.opstalk.order.domain.Order;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.jpa.domain.Specification;

/** {@link OrderSearchCondition} → JPA 조건. 조건이 4개라 메서드 이름 쿼리 대신 조합합니다 (docs/14 3.5). */
public final class OrderSpecifications {

    private OrderSpecifications() {}

    public static Specification<Order> matching(OrderSearchCondition condition) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (condition.ids() != null && !condition.ids().isEmpty()) {
                predicates.add(root.get("orderId").in(condition.ids()));
            }
            if (condition.status() != null) {
                predicates.add(cb.equal(root.get("status"), condition.status()));
            }
            if (condition.sku() != null && !condition.sku().isBlank()) {
                predicates.add(cb.equal(root.get("sku"), condition.sku().strip()));
            }
            if (condition.customerId() != null) {
                predicates.add(cb.equal(root.get("customerId"), condition.customerId()));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
