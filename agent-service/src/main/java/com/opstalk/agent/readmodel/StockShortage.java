package com.opstalk.agent.readmodel;

/**
 * 품목 하나에 걸린 재고 부족 보류 주문.
 *
 * @param shortOrders 보류 주문 수
 * @param shortQuantity 보류 주문 수량 합계
 */
public record StockShortage(long shortOrders, long shortQuantity) {}
