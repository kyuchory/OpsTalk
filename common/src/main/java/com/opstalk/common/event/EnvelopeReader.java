package com.opstalk.common.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;

/**
 * Kafka 메시지(JSON 문자열) ↔ {@link EventEnvelope} 변환.
 *
 * <p>리스너 사용 예 (docs/14 3.3):
 *
 * <pre>{@code
 * @KafkaListener(topics = Topics.STOCK_EVENTS, groupId = "order-service")
 * public void listen(ConsumerRecord<String, String> record) {
 *     EventEnvelope envelope = envelopeReader.read(record);
 *     switch (envelope.eventType()) {
 *         case EventTypes.STOCK_RESERVED -> orderSagaService.onStockReserved(envelope);
 *         default -> { }
 *     }
 * }
 * }</pre>
 */
public class EnvelopeReader {

    private final ObjectMapper objectMapper;

    public EnvelopeReader(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public EventEnvelope read(ConsumerRecord<String, String> record) {
        return read(record.value());
    }

    public EventEnvelope read(String json) {
        try {
            return objectMapper.readValue(json, EventEnvelope.class);
        } catch (JsonProcessingException e) {
            throw new EventFormatException("이벤트 봉투를 읽을 수 없습니다.", e);
        }
    }

    /** 봉투 → JSON 문자열. Outbox 에 저장하거나 테스트에서 직접 발행할 때 씁니다. */
    public String write(EventEnvelope envelope) {
        try {
            return objectMapper.writeValueAsString(envelope);
        } catch (JsonProcessingException e) {
            throw new EventFormatException("이벤트 봉투를 JSON 으로 바꿀 수 없습니다.", e);
        }
    }

    /** payload 를 이벤트별 record 로 변환합니다. */
    public <T> T payload(EventEnvelope envelope, Class<T> type) {
        return envelope.payloadAs(objectMapper, type);
    }
}
