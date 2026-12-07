package com.opstalk.order.infra;

import com.opstalk.order.domain.Order;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@link OrderLocking} 구현. Spring Data 가 이름 규칙({@code Impl})으로 {@link OrderRepository} 에 붙입니다.
 *
 * <p>JPA 의 {@code jakarta.persistence.lock.timeout} 힌트는 쓰지 않습니다. Hibernate 6.6 의 PostgreSQL 방언은
 * 0(즉시 실패)과 SKIP LOCKED 만 반영하고 양수 값은 무시해서, 한도 없이 기다리게 됩니다(PostgreSQL 에 {@code FOR UPDATE WAIT n}
 * 문법이 없음). 그래서 이 트랜잭션에만 {@code lock_timeout} 을 걸고 잠근 뒤 되돌립니다. IdempotencyExecutor 와 같은 방식입니다.
 */
@RequiredArgsConstructor
class OrderLockingImpl implements OrderLocking {

    private final EntityManager entityManager;
    private final JdbcTemplate jdbc;

    @Override
    public Optional<Order> findByIdForUpdate(long orderId) {
        jdbc.execute("SET LOCAL lock_timeout = " + LOCK_TIMEOUT_MILLIS);
        Order order = entityManager.find(Order.class, orderId, LockModeType.PESSIMISTIC_WRITE);
        // 잠금 대기 초과면 위에서 예외가 나고 트랜잭션이 실패 상태라 여기 오지 않음 (되돌릴 필요 없음)
        jdbc.execute("SET LOCAL lock_timeout = DEFAULT");
        return Optional.ofNullable(order);
    }
}
