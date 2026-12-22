package com.opstalk.common.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 아직 Kafka 로 발행하지 않은 outbox 행을 지표로 내보냅니다 (docs/11 9장, ADR-0027).
 *
 * <ul>
 *   <li>{@code opstalk.outbox.unpublished}: 미발행 행 수. 0 이 아닌 채로 오래 있으면 릴레이가 밀리거나 Kafka 가 멈춘 것
 *   <li>{@code opstalk.outbox.oldest.age}: 가장 오래된 미발행 행이 기다린 시간(초). 없으면 0
 * </ul>
 *
 * <p>값은 Prometheus 가 수집할 때(15초마다) 조회합니다. 미발행 부분 인덱스({@code idx_outbox_unpublished})를 타므로 가볍습니다. DB
 * 에 닿지 못하면 수집을 막지 않도록 NaN 을 돌려줍니다.
 */
public class OutboxMetrics implements MeterBinder {

    private static final Logger log = LoggerFactory.getLogger(OutboxMetrics.class);

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public OutboxMetrics(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("opstalk.outbox.unpublished", this, OutboxMetrics::unpublishedCount)
                .description("아직 Kafka 로 발행하지 않은 outbox 행 수")
                .register(registry);
        Gauge.builder("opstalk.outbox.oldest.age", this, OutboxMetrics::oldestAgeSeconds)
                .description("가장 오래된 미발행 outbox 행이 기다린 시간")
                .baseUnit("seconds")
                .register(registry);
    }

    double unpublishedCount() {
        try {
            Long count =
                    jdbc.queryForObject(
                            "SELECT count(*) FROM outbox WHERE published_at IS NULL", Long.class);
            return count == null ? 0 : count;
        } catch (DataAccessException e) {
            log.debug("미발행 outbox 수 조회 실패", e);
            return Double.NaN;
        }
    }

    double oldestAgeSeconds() {
        try {
            Timestamp oldest =
                    jdbc.queryForObject(
                            "SELECT min(created_at) FROM outbox WHERE published_at IS NULL",
                            Timestamp.class);
            if (oldest == null) {
                return 0;
            }
            return Math.max(0, Duration.between(oldest.toInstant(), clock.instant()).toMillis())
                    / 1000.0;
        } catch (DataAccessException e) {
            log.debug("가장 오래된 미발행 outbox 조회 실패", e);
            return Double.NaN;
        }
    }
}
