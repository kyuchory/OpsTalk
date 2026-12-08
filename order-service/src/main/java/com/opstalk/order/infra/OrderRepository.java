package com.opstalk.order.infra;

import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.order.domain.Order;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 주문 조회(JPA·조건 검색) + 변경 전 행 잠금({@link OrderLocking}). */
public interface OrderRepository
        extends JpaRepository<Order, Long>, JpaSpecificationExecutor<Order>, OrderLocking {

    /**
     * 타임아웃 후보 ID (docs/07 3장). 잠그지 않고 ID 만 가져오며, 처리는 한 건씩 잠가서 다시 확인합니다. 인덱스 {@code
     * idx_orders_status_pending(status, pending_since)}.
     */
    @Query(
            "select o.orderId from Order o where o.status = :status and o.pendingSince < :limit"
                    + " order by o.pendingSince")
    List<Long> findTimeoutCandidates(
            @Param("status") OrderStatus status, @Param("limit") Instant limit);
}
