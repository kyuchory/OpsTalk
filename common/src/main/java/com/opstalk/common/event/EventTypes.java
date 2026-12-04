package com.opstalk.common.event;

/**
 * 이벤트 이름 (docs/04 4·5장). 리스너 switch 의 case 에 쓸 수 있도록 상수로 둡니다.
 *
 * <p>이벤트 이름은 바꾸지 않습니다. 새 의미가 필요하면 새 이벤트를 추가합니다 (docs/04 호환성 규칙 3).
 */
public final class EventTypes {

    // ── order-events (발행: 주문 서비스) ──
    public static final String ORDER_CREATED = "OrderCreated";
    public static final String ORDER_RETRY_REQUESTED = "OrderRetryRequested";
    public static final String ORDER_CONFIRMED = "OrderConfirmed";
    public static final String ORDER_STOCK_SHORT = "OrderStockShort";
    public static final String ORDER_CANCELLED = "OrderCancelled";
    public static final String ORDER_SHIPPED = "OrderShipped";

    // ── stock-events (발행: 재고 서비스) ──
    public static final String STOCK_RESERVED = "StockReserved";
    public static final String STOCK_RESERVE_FAILED = "StockReserveFailed";
    public static final String STOCK_RELEASED = "StockReleased";
    public static final String STOCK_SHIPPED = "StockShipped";
    public static final String STOCK_RECEIVED = "StockReceived";

    private EventTypes() {}
}
