package com.opstalk.agent.action;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 확인 카드 항목을 실행할 때 쓰는 값 ({@code pending_action_item.params}, docs/02). 작업 종류마다 쓰는 필드만 채웁니다.
 *
 * <ul>
 *   <li>ORDER: customerId, sku, productName, qty
 *   <li>RECEIVE: sku, qty, memo
 *   <li>RETRY·SHIP: orderId
 *   <li>CANCEL: orderId, memo
 * </ul>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ItemParams(
        Long orderId, Long customerId, String sku, String productName, Integer qty, String memo) {

    public static ItemParams order(long customerId, String sku, String productName, int qty) {
        return new ItemParams(null, customerId, sku, productName, qty, null);
    }

    public static ItemParams receive(String sku, int qty, String memo) {
        return new ItemParams(null, null, sku, null, qty, memo);
    }

    public static ItemParams forOrder(long orderId, String memo) {
        return new ItemParams(orderId, null, null, null, null, memo);
    }
}
