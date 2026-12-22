package com.opstalk.common.outbox;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventHeaders;
import com.opstalk.common.trace.TraceContext;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 커밋된 outbox 행을 Kafka 로 발행합니다 (docs/07 8.2).
 *
 * <ul>
 *   <li>미발행 행을 id 순서로 잠그고, 다른 릴레이가 잡은 행은 건너뜀 ({@code FOR UPDATE SKIP LOCKED})
 *   <li>묶음을 id 순서로 모두 보낸 뒤 응답(acks=all)을 한꺼번에 기다림 → 앞에서부터 연달아 성공한 행에 {@code published_at} 기록
 *       (docs/performance.md 6장)
 *   <li>실패하면 처음 실패한 행에 사유를 기록하고 <b>그 자리에서 멈춤</b>. 그 행 뒤는 발행 표시를 하지 않아, 다음 주기에 그 행부터 순서대로 다시 보냄
 *   <li>배치가 가득 차면(밀려 있으면) 쉬지 않고 다음 배치를 이어 보냄. 한 주기에 최대 {@code max-drain}(기본 5초)까지
 *       (docs/performance.md 5장)
 * </ul>
 *
 * <p>전송 성공 후 {@code published_at} 기록 전에 서버가 죽으면 같은 이벤트가 한 번 더 나갑니다. 수신 측 {@code InboxGuard} 가
 * 걸러냅니다.
 */
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int MAX_ERROR_LENGTH = 1000;

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate tx;
    private final EnvelopeReader envelopeReader;
    private final OutboxProperties properties;

    public OutboxRelay(
            JdbcTemplate jdbc,
            KafkaTemplate<String, String> kafka,
            TransactionTemplate tx,
            EnvelopeReader envelopeReader,
            OutboxProperties properties) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.tx = tx;
        this.envelopeReader = envelopeReader;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${opstalk.outbox.poll-interval:500ms}")
    public void publishPending() {
        try {
            drain();
        } catch (Exception e) {
            // 스케줄러 경계: DB 장애 등으로 한 주기가 실패해도 다음 주기는 계속 돌아야 함
            log.error("Outbox 릴레이 주기 실패", e);
        }
    }

    /**
     * 배치가 가득 찬 동안 쉬지 않고 이어 발행합니다. 덜 찬 배치(밀린 것을 다 보냈거나 전송 실패로 멈춤)가 나오거나 {@code maxDrain} 이 지나면 멈춥니다.
     *
     * <p>바꾸기 전에는 배치 하나마다 0.5초를 쉬어, 주문 서비스(주문 1건에 이벤트 2개)가 초당 약 60건에서 밀렸다 (docs/performance.md 4장).
     *
     * @return 이번 주기에 발행한 행 수
     */
    public int drain() {
        long deadline = System.nanoTime() + properties.maxDrain().toNanos();
        int total = 0;
        while (true) {
            int published = publishBatch();
            total += published;
            if (published < properties.batchSize() || System.nanoTime() >= deadline) {
                return total;
            }
        }
    }

    /**
     * 미발행 행을 최대 {@code batchSize} 개 발행합니다.
     *
     * <p>묶음의 행을 id 순서대로 모두 {@code send()} 한 뒤 응답을 한꺼번에 기다리고, 앞에서부터 연달아 성공한 행만 한 번의 UPDATE 로 발행
     * 표시합니다. 행마다 응답을 기다리면 Kafka 왕복 시간만큼 줄을 서서, 주문 서비스가 초당 약 320행에서 밀렸다 (docs/performance.md 6장).
     *
     * <p>순서: 프로듀서 하나가 id 순서로 보내고 멱등 프로듀서가 파티션 안 순서를 지킨다. 같은 키(주문)는 같은 파티션이라 주문별 순서가 그대로다.
     *
     * @return 이번에 발행한 행 수
     */
    public int publishBatch() {
        Integer published =
                tx.execute(
                        status -> {
                            List<OutboxRow> rows =
                                    jdbc.query(
                                            """
                                            SELECT id, event_type, topic, message_key, payload::text AS payload
                                              FROM outbox
                                             WHERE published_at IS NULL
                                             ORDER BY id
                                             LIMIT ?
                                               FOR UPDATE SKIP LOCKED
                                            """,
                                            OutboxRow.MAPPER,
                                            properties.batchSize());
                            List<Sent> sent = sendAll(rows);
                            int count = awaitInOrder(sent);
                            markPublished(sent.subList(0, count));
                            return count;
                        });
        return published == null ? 0 : published;
    }

    /** 응답을 기다리지 않고 차례로 보냄. 보내는 단계에서 바로 실패하면(버퍼 가득 등) 그 행에서 멈춤 */
    private List<Sent> sendAll(List<OutboxRow> rows) {
        List<Sent> sent = new ArrayList<>(rows.size());
        for (OutboxRow row : rows) {
            String traceId = envelopeReader.read(row.payload()).traceId();
            try {
                sent.add(new Sent(row, traceId, kafka.send(record(row, traceId))));
            } catch (Exception e) {
                // 경계: 보내기 전 단계의 Kafka 오류. 뒤 행은 보내지 않음 (순서 유지)
                sent.add(new Sent(row, traceId, CompletableFuture.failedFuture(e)));
                break;
            }
        }
        return sent;
    }

    /**
     * id 순서로 응답을 확인해 앞에서부터 연달아 성공한 수를 돌려줌. 처음 실패한 행만 사유를 기록하고 멈춤 → 다음 주기에 그 행부터 다시 보냄. 뒤 행 중 이미 나간
     * 것은 한 번 더 나가고 수신 측 Inbox 가 거름.
     */
    private int awaitInOrder(List<Sent> sent) {
        long deadline = System.nanoTime() + properties.sendTimeout().toNanos();
        for (int i = 0; i < sent.size(); i++) {
            Sent s = sent.get(i);
            try (var ignored = TraceContext.open(s.traceId())) {
                long waitNanos = Math.max(0, deadline - System.nanoTime());
                s.result().get(waitNanos, TimeUnit.NANOSECONDS);
                log.info(
                        "이벤트 발행 outboxId={} eventType={} key={}",
                        s.row().id(),
                        s.row().eventType(),
                        s.row().key());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                recordFailure(s.row(), e);
                return i;
            } catch (Exception e) {
                // 경계: Kafka 장애·타임아웃
                recordFailure(s.row(), e);
                return i;
            }
        }
        return sent.size();
    }

    private void markPublished(List<Sent> published) {
        if (published.isEmpty()) {
            return;
        }
        Long[] ids = published.stream().map(s -> s.row().id()).toArray(Long[]::new);
        jdbc.update(
                "UPDATE outbox SET published_at = now(), attempt_count = attempt_count + 1"
                        + " WHERE id = ANY (?)",
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("bigint", ids)));
    }

    private static ProducerRecord<String, String> record(OutboxRow row, String traceId) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(row.topic(), row.key(), row.payload());
        record.headers().add(EventHeaders.EVENT_TYPE, row.eventType().getBytes(UTF_8));
        if (traceId != null) {
            record.headers().add(EventHeaders.TRACE_ID, traceId.getBytes(UTF_8));
        }
        return record;
    }

    private void recordFailure(OutboxRow row, Exception e) {
        jdbc.update(
                "UPDATE outbox SET attempt_count = attempt_count + 1, last_error = ? WHERE id = ?",
                truncate(String.valueOf(e)),
                row.id());
        log.warn(
                "이벤트 발행 실패, 다음 주기에 다시 시도 outboxId={} eventType={} key={}",
                row.id(),
                row.eventType(),
                row.key(),
                e);
    }

    private static String truncate(String message) {
        return message.length() <= MAX_ERROR_LENGTH
                ? message
                : message.substring(0, MAX_ERROR_LENGTH);
    }

    private record Sent(OutboxRow row, String traceId, CompletableFuture<?> result) {}

    private record OutboxRow(long id, String eventType, String topic, String key, String payload) {

        static final RowMapper<OutboxRow> MAPPER =
                (rs, rowNum) ->
                        new OutboxRow(
                                rs.getLong("id"),
                                rs.getString("event_type"),
                                rs.getString("topic"),
                                rs.getString("message_key"),
                                rs.getString("payload"));
    }
}
