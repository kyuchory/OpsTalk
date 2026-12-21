package com.opstalk.agent.readmodel;

/**
 * 품목별 재고 부족 보류 요약 (docs/09 5장).
 *
 * @param shortOrders 보류 주문 수
 * @param shortQuantity 보류 주문 수량 합계
 * @param available 현재 가용재고. 재고 현황에 없는 품목이면 null
 */
public record StockShortSummaryRow(
        String sku, String productName, long shortOrders, long shortQuantity, Integer available) {}
