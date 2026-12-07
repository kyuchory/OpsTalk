package com.opstalk.projector.application;

import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.Topics;
import com.opstalk.common.trace.TraceContext;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * 주문·재고 이벤트를 모두 구독합니다 (그룹 readmodel-projector, docs/04 7장). 봉투를 풀고 토픽별로 나눠 넘기기만 합니다 (docs/14 3.3).
 *
 * <p>처리 중 예외가 나면 공통 에러 핸들러가 1초 간격 3번 재시도 후 로그로 남깁니다 (04 common/kafka).
 */
@Component
@RequiredArgsConstructor
public class ReadModelEventListener {

    private final EnvelopeReader envelopeReader;
    private final OrderProjection orderProjection;
    private final StockProjection stockProjection;

    @KafkaListener(topics = {Topics.ORDER_EVENTS, Topics.STOCK_EVENTS})
    public void listen(ConsumerRecord<String, String> record) {
        EventEnvelope envelope = envelopeReader.read(record);
        try (var ignored = TraceContext.open(envelope.traceId())) {
            if (Topics.ORDER_EVENTS.equals(record.topic())) {
                orderProjection.apply(envelope);
            } else {
                stockProjection.apply(envelope);
            }
        }
    }
}
