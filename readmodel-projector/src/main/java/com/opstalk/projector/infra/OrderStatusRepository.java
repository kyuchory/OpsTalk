package com.opstalk.projector.infra;

import com.opstalk.common.event.payload.OrderCreatedPayload;
import java.sql.Timestamp;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** readmodel.order_status 쓰기 (docs/09 3장). 주문 이벤트는 키(orderId)가 같아 순서대로 오므로 받은 순서대로 덮어씀 */
@Repository
@RequiredArgsConstructor
public class OrderStatusRepository {

    private final JdbcTemplate jdbc;

    /** PENDING 행 생성. 이미 있으면 그대로 (재구축·재전달 대비) */
    public void insertPending(OrderCreatedPayload p, Instant at) {
        jdbc.update(
                """
                INSERT INTO order_status (order_id, customer_id, customer_name, customer_grade,
                                          sku, product_name, quantity, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?)
                ON CONFLICT (order_id) DO NOTHING
                """,
                p.orderId(),
                p.customerId(),
                p.customerName(),
                p.customerGrade().name(),
                p.sku(),
                p.productName(),
                p.quantity(),
                Timestamp.from(p.createdAt()),
                Timestamp.from(at));
    }

    /**
     * 상태 변경.
     *
     * @param shortReason STOCK_SHORT 일 때만 값, 그 외에는 null 로 지움
     * @return 바뀐 행 수. 0 이면 OrderCreated 를 아직 못 받은 주문
     */
    public int updateStatus(long orderId, String status, String shortReason, Instant at) {
        return jdbc.update(
                """
                UPDATE order_status SET status = ?, short_reason = ?, updated_at = ?
                 WHERE order_id = ?
                """,
                status,
                shortReason,
                Timestamp.from(at),
                orderId);
    }
}
