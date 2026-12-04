package com.opstalk.common.event;

/** 봉투의 aggregateType 값 */
public final class AggregateTypes {

    /** aggregateId = 주문 ID */
    public static final String ORDER = "ORDER";

    /** aggregateId = sku */
    public static final String STOCK = "STOCK";

    private AggregateTypes() {}
}
