package com.opstalk.common.event;

/** Kafka 토픽 이름 (docs/04 1장). {@code @KafkaListener(topics = Topics.ORDER_EVENTS)} 처럼 씁니다. */
public final class Topics {

    /** 발행: 주문 서비스 / 메시지 키: orderId */
    public static final String ORDER_EVENTS = "order-events";

    /** 발행: 재고 서비스 / 메시지 키: 주문 관련은 orderId, 입고는 sku */
    public static final String STOCK_EVENTS = "stock-events";

    private Topics() {}
}
