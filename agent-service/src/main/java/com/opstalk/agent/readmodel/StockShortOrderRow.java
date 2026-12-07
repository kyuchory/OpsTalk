package com.opstalk.agent.readmodel;

import com.opstalk.common.event.type.CustomerGrade;
import java.time.Instant;

/**
 * 재고 부족 보류 주문 + 그 품목의 가용재고 (재처리 판단용, docs/09 5장).
 *
 * @param available 품목의 현재 가용재고. 재고 현황에 없는 품목(없는 sku 로 보류된 주문)이면 null
 */
public record StockShortOrderRow(
        long orderId,
        String customerName,
        CustomerGrade customerGrade,
        String sku,
        String productName,
        int quantity,
        Instant createdAt,
        Integer available) {}
