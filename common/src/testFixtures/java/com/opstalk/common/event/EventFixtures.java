package com.opstalk.common.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.common.event.payload.OrderCancelledPayload;
import com.opstalk.common.event.payload.OrderConfirmedPayload;
import com.opstalk.common.event.payload.OrderCreatedPayload;
import com.opstalk.common.event.payload.OrderRetryRequestedPayload;
import com.opstalk.common.event.payload.OrderShippedPayload;
import com.opstalk.common.event.payload.OrderStockShortPayload;
import com.opstalk.common.event.payload.StockReceivedPayload;
import com.opstalk.common.event.payload.StockReleasedPayload;
import com.opstalk.common.event.payload.StockReserveFailedPayload;
import com.opstalk.common.event.payload.StockReservedPayload;
import com.opstalk.common.event.payload.StockShippedPayload;
import com.opstalk.common.event.type.CancelReason;
import com.opstalk.common.event.type.CustomerGrade;
import com.opstalk.common.event.type.OrderChannel;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.event.type.StockShortReason;
import java.time.Instant;
import java.util.UUID;

/**
 * 상대 서비스 없이 이벤트를 만들어 테스트하기 위한 도구 (docs/13 7.1).
 *
 * <p>기본값은 docs/04 의 예시 JSON 과 같습니다. 계약이 바뀌면 이 클래스가 컴파일되지 않거나 {@code EventContractTest} 가 실패해서 양쪽
 * 테스트가 함께 어긋남을 알려 줍니다.
 *
 * <pre>{@code
 * EventEnvelope e = EventFixtures.orderCreated(1023L, "A-100", 30);
 * kafkaTemplate.send(Topics.ORDER_EVENTS, "1023", EventFixtures.toJson(e));
 * }</pre>
 */
public final class EventFixtures {

    public static final String CUSTOMER_NAME = "OO상사";
    public static final String PRODUCT_NAME = "무선 바코드 스캐너";
    public static final String TRACE_ID = "test-trace";
    public static final long OPERATOR_ID = 1L;

    private static final ObjectMapper JSON = EventJson.newObjectMapper();

    private EventFixtures() {}

    // ── order-events ─────────────────────────────────────────

    public static EventEnvelope orderCreated(long orderId, String sku, int quantity) {
        return orderCreated(
                new OrderCreatedPayload(
                        orderId,
                        1L,
                        CUSTOMER_NAME,
                        CustomerGrade.PRIORITY,
                        sku,
                        PRODUCT_NAME,
                        quantity,
                        OrderChannel.MANUAL,
                        Instant.now()));
    }

    public static EventEnvelope orderCreated(OrderCreatedPayload payload) {
        return order(EventTypes.ORDER_CREATED, payload.orderId(), payload);
    }

    public static EventEnvelope orderRetryRequested(
            long orderId, String sku, int quantity, int retryCount) {
        return order(
                EventTypes.ORDER_RETRY_REQUESTED,
                orderId,
                new OrderRetryRequestedPayload(orderId, sku, quantity, retryCount));
    }

    public static EventEnvelope orderConfirmed(long orderId, String sku, int quantity) {
        return order(
                EventTypes.ORDER_CONFIRMED,
                orderId,
                new OrderConfirmedPayload(orderId, CUSTOMER_NAME, sku, quantity));
    }

    public static EventEnvelope orderStockShort(
            long orderId,
            String sku,
            int quantity,
            StockShortReason reason,
            Integer availableAtCheck) {
        return order(
                EventTypes.ORDER_STOCK_SHORT,
                orderId,
                new OrderStockShortPayload(
                        orderId, CUSTOMER_NAME, sku, quantity, reason, availableAtCheck));
    }

    public static EventEnvelope orderCancelled(
            long orderId,
            String sku,
            int quantity,
            OrderStatus previousStatus,
            CancelReason reason) {
        return order(
                EventTypes.ORDER_CANCELLED,
                orderId,
                new OrderCancelledPayload(
                        orderId, CUSTOMER_NAME, sku, quantity, previousStatus, reason));
    }

    public static EventEnvelope orderShipped(long orderId, String sku, int quantity) {
        return order(
                EventTypes.ORDER_SHIPPED,
                orderId,
                new OrderShippedPayload(orderId, CUSTOMER_NAME, sku, quantity));
    }

    // ── stock-events ─────────────────────────────────────────

    public static EventEnvelope stockReserved(
            long orderId, String sku, int quantity, Snapshot snapshot) {
        return stockForOrder(
                EventTypes.STOCK_RESERVED,
                orderId,
                new StockReservedPayload(orderId, sku, quantity, snapshot));
    }

    public static EventEnvelope stockReserveFailed(
            long orderId, String sku, int quantity, StockShortReason reason, Integer available) {
        return stockForOrder(
                EventTypes.STOCK_RESERVE_FAILED,
                orderId,
                new StockReserveFailedPayload(orderId, sku, quantity, reason, available));
    }

    public static EventEnvelope stockReleased(
            long orderId, String sku, int quantity, Snapshot snapshot) {
        return stockForOrder(
                EventTypes.STOCK_RELEASED,
                orderId,
                new StockReleasedPayload(orderId, sku, quantity, snapshot));
    }

    public static EventEnvelope stockShipped(
            long orderId, String sku, int quantity, Snapshot snapshot) {
        return stockForOrder(
                EventTypes.STOCK_SHIPPED,
                orderId,
                new StockShippedPayload(orderId, sku, quantity, snapshot));
    }

    public static EventEnvelope stockReceived(
            long receiptId, String sku, int quantity, Snapshot snapshot) {
        // 입고는 주문과 무관하므로 aggregateId = sku (docs/04 1장 메시지 키)
        return envelope(
                EventTypes.STOCK_RECEIVED,
                AggregateTypes.STOCK,
                sku,
                new StockReceivedPayload(receiptId, sku, PRODUCT_NAME, quantity, snapshot));
    }

    // ── 공통 ────────────────────────────────────────────────

    /** 원하는 페이로드로 봉투를 직접 만듭니다. 매번 새 eventId */
    public static EventEnvelope envelope(
            String eventType, String aggregateType, String aggregateId, Object payload) {
        return new EventEnvelope(
                UUID.randomUUID(),
                eventType,
                EventEnvelope.CURRENT_SCHEMA_VERSION,
                Instant.now(),
                aggregateType,
                aggregateId,
                TRACE_ID,
                OPERATOR_ID,
                JSON.valueToTree(payload));
    }

    /** 같은 eventId 로 다시 보내기 (중복 수신 테스트용) */
    public static EventEnvelope duplicateOf(EventEnvelope envelope) {
        return envelope;
    }

    /** Kafka 로 보낼 JSON 문자열 */
    public static String toJson(EventEnvelope envelope) {
        return new EnvelopeReader(JSON).write(envelope);
    }

    /** Kafka 메시지 키 (같은 주문 = 같은 파티션) */
    public static String key(EventEnvelope envelope) {
        return envelope.aggregateId();
    }

    private static EventEnvelope order(String eventType, long orderId, Object payload) {
        return envelope(eventType, AggregateTypes.ORDER, String.valueOf(orderId), payload);
    }

    // 주문 관련 재고 이벤트: 메시지 키는 orderId (docs/04 1장)
    private static EventEnvelope stockForOrder(String eventType, long orderId, Object payload) {
        return envelope(eventType, AggregateTypes.STOCK, String.valueOf(orderId), payload);
    }
}
