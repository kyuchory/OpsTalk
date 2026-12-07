package com.opstalk.order.application;

import com.opstalk.common.event.type.OrderChannel;

/** 주문 등록 입력. 품명은 호출자가 재고 API 로 확인한 값(스냅샷)이고, 품목 존재 여부는 여기서 검사하지 않습니다 (docs/06 3장). */
public record CreateOrderCommand(
        long customerId, String sku, String productName, int quantity, OrderChannel channel) {}
