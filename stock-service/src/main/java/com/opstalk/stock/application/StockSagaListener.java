package com.opstalk.stock.application;

import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.EventTypes;
import com.opstalk.common.event.Topics;
import com.opstalk.common.trace.TraceContext;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * order-events 구독 (그룹 stock-service, docs/04 7장). 봉투를 풀고 분기만 합니다 (docs/04 8장, docs/14 3.3).
 *
 * <p>이벤트의 traceId 를 열어 두므로, 이 안에서 남기는 로그와 발행하는 결과 이벤트가 주문 요청과 같은 traceId 를 가집니다.
 */
@Component
@RequiredArgsConstructor
public class StockSagaListener {

    private final EnvelopeReader envelopeReader;
    private final ReservationService reservationService;

    @KafkaListener(topics = Topics.ORDER_EVENTS)
    public void listen(ConsumerRecord<String, String> record) {
        EventEnvelope e = envelopeReader.read(record);
        try (var ignored = TraceContext.open(e.traceId())) {
            switch (e.eventType()) {
                case EventTypes.ORDER_CREATED, EventTypes.ORDER_RETRY_REQUESTED ->
                        reservationService.reserve(e);
                case EventTypes.ORDER_CANCELLED -> reservationService.release(e);
                case EventTypes.ORDER_SHIPPED -> reservationService.ship(e);
                default -> {} // 관심 없는 이벤트 (OrderConfirmed 등): 아무것도 안 하고 커밋
            }
        }
    }
}
