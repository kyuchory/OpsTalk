package com.opstalk.stock.infra;

import com.opstalk.stock.domain.StockNumbers;
import java.util.Optional;

/**
 * 재고 수량 변경 4종 (docs/07 4장). 모두 UPDATE 한 문장으로 판단·변경하고, 변경 직후 수치를 RETURNING 으로 받습니다.
 *
 * <p>PostgreSQL 은 UPDATE 중인 행을 자동으로 잠그므로 문장 단위로 원자적입니다. 따로 SELECT FOR UPDATE 를 하지 않습니다. 모든 변경은
 * {@code version = version + 1} 을 함께 해서 이벤트 순서를 판단할 수 있게 합니다.
 */
public interface StockQuantityUpdates {

    /** 예약: 가용(on_hand - reserved)이 충분할 때만 반영. 부족하거나 품목이 없으면 empty */
    Optional<StockNumbers> reserveIfAvailable(String sku, int quantity);

    /**
     * 예약 해제: 예약 행으로 수량을 확인한 뒤 부르므로 조건 없음. 예약보다 많이 풀면 CHECK 제약 위반 예외
     *
     * @return 품목이 없으면 empty
     */
    Optional<StockNumbers> release(String sku, int quantity);

    /** 출고: 실재고와 예약을 함께 차감. 예약보다 많이 빼면 CHECK 제약 위반 예외. 품목이 없으면 empty */
    Optional<StockNumbers> ship(String sku, int quantity);

    /** 입고: 실재고 증가. 품목이 없으면 empty */
    Optional<StockNumbers> receive(String sku, int quantity);
}
