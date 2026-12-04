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
 * <p>상태 전이(해제·출고)는 재고 측 Saga(feat/13)에서 추가합니다.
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
