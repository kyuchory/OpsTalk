package com.opstalk.common.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.common.event.AggregateTypes;
import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.Topics;
import com.opstalk.common.trace.TraceContext;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 보낼 이벤트를 업무 변경과 같은 트랜잭션에서 outbox 테이블에 기록합니다 (docs/07 8.1).
 *
 * <p>커밋되면 {@link OutboxRelay} 가 반드시 발행하고, 롤백되면 기록도 사라져 발행되지 않습니다. 이벤트 발행은 이 클래스로만 합니다 ({@code
 * KafkaTemplate} 직접 사용 금지, docs/14 3.2).
 *
 * <pre>{@code
 * @Transactional
 * public OrderResult ship(Long orderId, Long operatorId) {
 *     Order order = orders.findByIdForUpdate(orderId).orElseThrow(...);
 *     order.ship(clock.instant());
 *     outbox.append(Topics.ORDER_EVENTS, order.getOrderId().toString(),
 *             EventTypes.ORDER_SHIPPED, OrderShippedPayload.from(order), operatorId);
 *     return OrderResult.from(order);
 * }
 * }</pre>
 *
 * <p>JPA 엔티티 없이 JDBC 로 기록합니다. 같은 커넥션을 쓰므로 서비스의 JPA 트랜잭션에 그대로 참여합니다.
 */
public class OutboxAppender {

    private static final Logger log = LoggerFactory.getLogger(OutboxAppender.class);

    private final JdbcTemplate jdbc;
    private final EnvelopeReader envelopeReader;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public OutboxAppender(
            JdbcTemplate jdbc,
            EnvelopeReader envelopeReader,
            ObjectMapper objectMapper,
            Clock clock) {
        this.jdbc = jdbc;
        this.envelopeReader = envelopeReader;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * 이벤트를 봉투에 담아 outbox 에 기록합니다. 업무 트랜잭션 없이 부르면 예외가 납니다.
     *
     * @param topic {@link Topics} 의 토픽
     * @param key Kafka 메시지 키이자 봉투의 aggregateId. 주문 이벤트는 orderId, 입고는 sku (docs/04 1장)
     * @param eventType {@code EventTypes} 의 이름
     * @param payload 이벤트별 payload record
     * @param operatorId 작업을 실행한 운영자. 시스템 발생이면 null
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(
            String topic, String key, String eventType, Object payload, Long operatorId) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(payload, "payload");

        EventEnvelope envelope =
                new EventEnvelope(
                        UUID.randomUUID(),
                        eventType,
                        EventEnvelope.CURRENT_SCHEMA_VERSION,
                        clock.instant(),
                        aggregateTypeOf(topic),
                        key,
                        TraceContext.currentTraceId(), // 요청·이벤트에서 이어받은 값. 시스템 발생이면 null
                        operatorId,
                        objectMapper.valueToTree(payload));

        jdbc.update(
                """
                INSERT INTO outbox (event_id, event_type, topic, message_key, payload)
                VALUES (?, ?, ?, ?, ?::jsonb)
                """,
                envelope.eventId(),
                eventType,
                topic,
                key,
                envelopeReader.write(envelope));

        log.info(
                "이벤트 기록 eventType={} topic={} key={} eventId={}",
                eventType,
                topic,
                key,
                envelope.eventId());
    }

    private static String aggregateTypeOf(String topic) {
        if (Topics.ORDER_EVENTS.equals(topic)) {
            return AggregateTypes.ORDER;
        }
        if (Topics.STOCK_EVENTS.equals(topic)) {
            return AggregateTypes.STOCK;
        }
        throw new IllegalArgumentException("알 수 없는 토픽입니다: " + topic);
    }
}
