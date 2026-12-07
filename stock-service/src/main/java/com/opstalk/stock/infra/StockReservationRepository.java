package com.opstalk.stock.infra;

import com.opstalk.stock.domain.StockReservation;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockReservationRepository extends JpaRepository<StockReservation, Long> {

    /**
     * 예약 행을 비관적 락(SELECT ... FOR UPDATE)으로 조회. 예약 상태를 보고 판단하는 모든 경로(예약·해제·출고)는 이것으로 시작합니다.
     *
     * <p>잠금 순서는 항상 stock_reservation → stock (docs/07 4장). 행이 없으면 잠그지 않습니다(PK 가 중복 생성을 막음).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM StockReservation r WHERE r.orderId = :orderId")
    Optional<StockReservation> findByIdForUpdate(@Param("orderId") long orderId);
}
