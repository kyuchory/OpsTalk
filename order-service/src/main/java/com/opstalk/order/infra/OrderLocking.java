package com.opstalk.order.infra;

import com.opstalk.order.domain.Order;
import java.util.Optional;

/**
 * 주문 상태를 바꾸기 전 행 잠금 (docs/07 3장). 같은 주문의 API 요청(출고·취소·재처리), Saga 이벤트, 타임아웃이 서로의 변경을 덮어쓰지 않게 합니다.
 */
public interface OrderLocking {

    /** 대기 한도 3초 */
    long LOCK_TIMEOUT_MILLIS = 3000;

    /**
     * {@code SELECT ... FOR UPDATE} 로 주문을 잠그고 가져옵니다. 트랜잭션 안에서만 부를 수 있고, 잠금은 커밋·롤백 때 풀립니다.
     *
     * <p>다른 트랜잭션이 잡고 있으면 기다리고, {@value #LOCK_TIMEOUT_MILLIS}ms 를 넘기면 {@code
     * PessimisticLockingFailureException} 이 납니다. 이때 트랜잭션은 이미 실패 상태라 롤백해야 합니다.
     *
     * @return 주문이 없으면 empty
     */
    Optional<Order> findByIdForUpdate(long orderId);
}
