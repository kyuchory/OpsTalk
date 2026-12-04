package com.opstalk.stock.infra;

import com.opstalk.stock.domain.StockReceipt;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StockReceiptRepository extends JpaRepository<StockReceipt, Long> {

    Page<StockReceipt> findBySkuOrderByReceivedAtDescReceiptIdDesc(String sku, Pageable pageable);
}
