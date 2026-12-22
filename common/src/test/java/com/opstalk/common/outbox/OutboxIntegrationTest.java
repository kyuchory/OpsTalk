package com.opstalk.common.outbox;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.opstalk.common.IntegrationTestBase;
import com.opstalk.common.event.AggregateTypes;
import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.EventHeaders;
import com.opstalk.common.event.EventTypes;
import com.opstalk.common.event.Topics;
import com.opstalk.common.event.payload.OrderShippedPayload;
import com.opstalk.common.trace.TraceContext;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;

/** 04 완료 기준: Outbox 롤백·커밋·Kafka 장애 복구 (docs/12, docs/07 8장). */
class OutboxIntegrationTest extends IntegrationTestBase {

    private static final Duration WAIT = Duration.ofSeconds(15);

    @Autowired OutboxAppender outbox;
    @Autowired EnvelopeReader envelopeReader;

    @Test
    void 업무_트랜잭션이_롤백되면_이벤트가_발행되지_않는다() {
        // given
        String key = newKey();

        // when: 업무 처리 중 실패해 롤백
        tx.executeWithoutResult(
                status -> {
                    appendShipped(key, 1);
                    status.setRollbackOnly();
                });

        // then: outbox 에도 Kafka 에도 없음
        assertThat(outboxCount(key)).isZero();
        assertThat(readMessages(Topics.ORDER_EVENTS, key, 1, Duration.ofSeconds(3))).isEmpty();
    }

    @Test
    void 커밋되면_이벤트가_발행된다() {
        // given
        String key = newKey();

        // when: 요청 traceId 안에서 업무 트랜잭션 커밋
        try (var ignored = TraceContext.open("trace-04")) {
            tx.executeWithoutResult(status -> appendShipped(key, 7L));
        }

        // then: 메시지 키·헤더·봉투가 계약대로
        List<ConsumerRecord<String, String>> messages =
                readMessages(Topics.ORDER_EVENTS, key, 1, WAIT);
        assertThat(messages).hasSize(1);
        ConsumerRecord<String, String> message = messages.get(0);
        assertThat(header(message, EventHeaders.EVENT_TYPE)).isEqualTo(EventTypes.ORDER_SHIPPED);
        assertThat(header(message, EventHeaders.TRACE_ID)).isEqualTo("trace-04");

        EventEnvelope envelope = envelopeReader.read(message.value());
        assertThat(envelope.eventType()).isEqualTo(EventTypes.ORDER_SHIPPED);
        assertThat(envelope.aggregateType()).isEqualTo(AggregateTypes.ORDER);
        assertThat(envelope.aggregateId()).isEqualTo(key);
        assertThat(envelope.traceId()).isEqualTo("trace-04");
        assertThat(envelope.operatorId()).isEqualTo(7L);
        assertThat(envelopeReader.payload(envelope, OrderShippedPayload.class).sku())
                .isEqualTo("A-100");

        await().atMost(WAIT).until(() -> unpublishedCount(key) == 0);
    }

    @Test
    void Kafka가_멈춘_동안_쌓인_이벤트가_복구_후_순서대로_발행된다() {
        // given: Kafka 중단
        String key = newKey();
        pauseKafka();
        List<UUID> eventIds;
        try {
            // when: 같은 주문(키)의 이벤트 3개를 차례로 커밋
            for (int i = 0; i < 3; i++) {
                tx.executeWithoutResult(status -> appendShipped(key, 1L));
            }
            eventIds = eventIdsInOrder(key);

            // then: 첫 행만 시도하다 실패하고 멈춤 (뒤 행을 먼저 보내지 않음)
            await().atMost(WAIT)
                    .until(
                            () ->
                                    attemptCount(eventIds.get(0)) > 0
                                            && lastError(eventIds.get(0)) != null);
            assertThat(unpublishedCount(key)).isEqualTo(3);
            assertThat(attemptCount(eventIds.get(1))).isZero();
            assertThat(attemptCount(eventIds.get(2))).isZero();
        } finally {
            resumeKafka();
        }

        // then: 복구 후 3개 모두 처음 기록한 순서대로 도착
        await().atMost(Duration.ofSeconds(30)).until(() -> unpublishedCount(key) == 0);
        List<UUID> received =
                readMessages(Topics.ORDER_EVENTS, key, 3, WAIT).stream()
                        .map(message -> envelopeReader.read(message.value()).eventId())
                        .distinct() // 중복 발행은 허용 (수신 측 Inbox 가 거름)
                        .toList();
        assertThat(received).containsExactlyElementsOf(eventIds);
    }

    @Test
    void 배치를_넘는_이벤트도_묶음으로_보내며_순서대로_한_번씩_발행된다() {
        // given: 같은 주문(키) 이벤트 250개 = 배치(100) 2개 반. 한 트랜잭션에 커밋해 한꺼번에 밀려 있게 함
        String key = newKey();
        tx.executeWithoutResult(
                status -> {
                    for (int i = 0; i < 250; i++) {
                        appendShipped(key, 1L);
                    }
                });
        List<UUID> eventIds = eventIdsInOrder(key);

        // when: 릴레이가 묶음으로 보냄
        await().atMost(Duration.ofSeconds(30)).until(() -> unpublishedCount(key) == 0);

        // then: 기록한 순서 그대로, Kafka 가 멀쩡하면 중복 없이
        List<UUID> received =
                readMessages(Topics.ORDER_EVENTS, key, 250, WAIT).stream()
                        .map(message -> envelopeReader.read(message.value()).eventId())
                        .toList();
        assertThat(received).containsExactlyElementsOf(eventIds);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM outbox WHERE message_key = ? AND"
                                        + " attempt_count = 1",
                                Integer.class,
                                key))
                .isEqualTo(250);
    }

    @Test
    void 업무_트랜잭션_없이_기록하면_예외가_난다() {
        // when & then: 트랜잭션 밖이면 기록 자체를 거부
        assertThatThrownBy(() -> appendShipped(newKey(), 1L))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private void appendShipped(String key, long operatorId) {
        outbox.append(
                Topics.ORDER_EVENTS,
                key,
                EventTypes.ORDER_SHIPPED,
                new OrderShippedPayload(1023L, "OO상사", "A-100", 30),
                operatorId);
    }

    private int outboxCount(String key) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM outbox WHERE message_key = ?", Integer.class, key);
    }

    private int unpublishedCount(String key) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM outbox WHERE message_key = ? AND published_at IS NULL",
                Integer.class,
                key);
    }

    private List<UUID> eventIdsInOrder(String key) {
        return jdbc.queryForList(
                "SELECT event_id FROM outbox WHERE message_key = ? ORDER BY id", UUID.class, key);
    }

    private int attemptCount(UUID eventId) {
        return jdbc.queryForObject(
                "SELECT attempt_count FROM outbox WHERE event_id = ?", Integer.class, eventId);
    }

    private String lastError(UUID eventId) {
        Map<String, Object> row =
                jdbc.queryForMap("SELECT last_error FROM outbox WHERE event_id = ?", eventId);
        return (String) row.get("last_error");
    }

    private static String header(ConsumerRecord<String, String> message, String name) {
        return new String(message.headers().lastHeader(name).value(), UTF_8);
    }
}
