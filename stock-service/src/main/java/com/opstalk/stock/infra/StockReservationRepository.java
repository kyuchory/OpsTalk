package com.opstalk.stock.infra;

import com.opstalk.stock.domain.StockReservation;
import org.springframework.data.jpa.repository.JpaRepository;

/** 예약 내역. 사용은 재고 측 Saga(feat/13)에서 합니다. */
public interface StockReservationRepository extends JpaRepository<StockReservation, Long> {}
