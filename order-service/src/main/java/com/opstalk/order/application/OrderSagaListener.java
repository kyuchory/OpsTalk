package com.opstalk.order.application;

import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.EventTypes;
import com.opstalk.common.event.Topics;
import com.opstalk.common.trace.TraceContext;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** stock-events 구독 (docs/04 6장). 예약 결과만 처리하고 나머지(입고·해제·출고)는 그냥 커밋합니다. */
@Component
@RequiredArgsConstructor
public class OrderSagaListener {

    private final EnvelopeReader envelopeReader;
    private final OrderSagaService orderSagaService;

    @KafkaListener(topics = Topics.STOCK_EVENTS)
    public void listen(ConsumerRecord<String, String> record) {
        EventEnvelope e = envelopeReader.read(record);
        try (var ignored = TraceContext.open(e.traceId())) {
            switch (e.eventType()) {
                case EventTypes.STOCK_RESERVED -> orderSagaService.onStockReserved(e);
                case EventTypes.STOCK_RESERVE_FAILED -> orderSagaService.onStockReserveFailed(e);
                default -> {} // 관심 없는 이벤트 (StockReceived 등)
            }
        }
    }
}
