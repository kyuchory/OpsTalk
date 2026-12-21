package com.opstalk.stock.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.domain.Persistable;

/**
 * 주문별 예약 내역 (주문당 1행). 보상·출고 때 "얼마를 잡았는지" 기억합니다.
 *
 * <p>ID 가 주문 서비스의 orderId(직접 할당)라서 {@link Persistable} 을 구현합니다. 그렇지 않으면 save 할 때마다 Spring Data 가
 * "있는 행인지" 확인하려고 SELECT 를 한 번 더 합니다 (docs/02 7장).
 *
 * <p>상태 전이는 주문 이벤트로만 일어나므로(운영자 요청 아님) 위반 시 예외 대신 boolean 을 돌려줍니다 (docs/14 3.4, docs/03 2장).
 */
@Entity
@Table(name = "stock_reservation")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StockReservation implements Persistable<Long> {

    @Id private Long orderId;

    private String sku;

    private int quantity;

    @Enumerated(EnumType.STRING)
    private ReservationStatus status;

    private Instant createdAt;

    private Instant updatedAt;

    @Transient private boolean isNew = true;

    /** 예약 성공 */
    public static StockReservation reserved(long orderId, String sku, int quantity, Instant now) {
        StockReservation reservation = new StockReservation();
        reservation.orderId = orderId;
        reservation.sku = sku;
        reservation.quantity = quantity;
        reservation.status = ReservationStatus.RESERVED;
        reservation.createdAt = now;
        reservation.updatedAt = now;
        return reservation;
    }

    /**
     * 예약보다 취소가 먼저 온 주문의 방어행 (RELEASED, 수량 0). 뒤늦게 온 예약 이벤트가 이 행을 보고 예약하지 않게 합니다 (docs/03 2장,
     * docs/05 6장).
     */
    public static StockReservation releasedTombstone(long orderId, String sku, Instant now) {
        StockReservation reservation = new StockReservation();
        reservation.orderId = orderId;
        reservation.sku = sku;
        reservation.quantity = 0;
        reservation.status = ReservationStatus.RELEASED;
        reservation.createdAt = now;
        reservation.updatedAt = now;
        return reservation;
    }

    public boolean isReserved() {
        return status == ReservationStatus.RESERVED;
    }

    /** 취소 → 해제. RESERVED 일 때만 전이하고 true */
    public boolean release(Instant now) {
        return transit(ReservationStatus.RELEASED, now);
    }

    /** 출고 → 차감 완료. RESERVED 일 때만 전이하고 true */
    public boolean ship(Instant now) {
        return transit(ReservationStatus.SHIPPED, now);
    }

    private boolean transit(ReservationStatus next, Instant now) {
        if (status != ReservationStatus.RESERVED) {
            return false;
        }
        status = next;
        updatedAt = now;
        return true;
    }

    @Override
    public Long getId() {
        return orderId;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }
}
