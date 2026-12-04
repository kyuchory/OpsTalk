package com.opstalk.common.inbox;

import com.opstalk.common.event.EventEnvelope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이벤트 수신 멱등성 (docs/07 6장). Kafka 는 최소 1회 전달이라 같은 이벤트가 다시 올 수 있습니다.
 *
 * <p>리스너가 부르는 application 서비스 메서드의 첫 줄에서 호출합니다.
 *
 * <pre>{@code
 * @Transactional
 * public void onStockReserved(EventEnvelope envelope) {
 *     if (!inbox.tryMarkProcessed(envelope)) {
 *         return; // 이미 처리한 이벤트
 *     }
 *     // 업무 처리
 * }
 * }</pre>
 *
 * <p>테이블: 서비스 스키마의 {@code processed_events} (docs/ddl/common-tables.sql).
 */
public class InboxGuard {

    private static final Logger log = LoggerFactory.getLogger(InboxGuard.class);

    private final JdbcTemplate jdbc;

    public InboxGuard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 처음 보는 이벤트면 기록하고 true, 이미 처리했으면 false.
     *
     * <p>반드시 업무 처리와 같은 트랜잭션에서 불러야 합니다. 업무가 실패해 롤백되면 이 기록도 사라져 재전달 때 다시 처리되고, 커밋되면 기록이 남아 재전달을
     * 건너뜁니다. 트랜잭션 밖에서 부르면 예외가 납니다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryMarkProcessed(EventEnvelope envelope) {
        // PK 충돌 예외를 잡으면 트랜잭션이 rollback-only 가 되므로, 예외 없이 0행이 되는 ON CONFLICT 를 씀
        int inserted =
                jdbc.update(
                        """
                        INSERT INTO processed_events (event_id, event_type)
                        VALUES (?, ?)
                        ON CONFLICT (event_id) DO NOTHING
                        """,
                        envelope.eventId(),
                        envelope.eventType());
        if (inserted == 0) {
            log.warn("중복 이벤트 무시 eventId={} eventType={}", envelope.eventId(), envelope.eventType());
            return false;
        }
        return true;
    }
}
