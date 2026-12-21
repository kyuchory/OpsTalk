package com.opstalk.stock.infra;

import com.opstalk.stock.domain.Stock;
import org.springframework.data.jpa.repository.JpaRepository;

/** 재고 조회(JPA) + 수량 변경(조건부 UPDATE, {@link StockQuantityUpdates}). */
public interface StockRepository extends JpaRepository<Stock, String>, StockQuantityUpdates {}
