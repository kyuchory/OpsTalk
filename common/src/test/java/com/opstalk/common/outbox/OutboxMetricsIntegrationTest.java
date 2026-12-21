package com.opstalk.common.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.opstalk.common.IntegrationTestBase;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

/** 미발행 outbox 지표 (33b, docs/11 9장). */
class OutboxMetricsIntegrationTest extends IntegrationTestBase {

    @Autowired OutboxMetrics outboxMetrics;

    @Test
    void 미발행_행_수와_가장_오래_기다린_시간을_낸다() {
        // given
        MeterRegistry registry = new SimpleMeterRegistry();
        outboxMetrics.bindTo(registry);

        tx.executeWithoutResult(
                status -> {
                    // when: 90초 전에 쌓인 미발행 행 (커밋하지 않아 릴레이는 보지 못함)
                    jdbc.update(
                            """
                            INSERT INTO outbox (event_id, event_type, topic, message_key, payload, created_at)
                            VALUES (?, 'OrderShipped', 'order-events', ?, '{}'::jsonb, now() - interval '90 seconds')
                            """,
                            UUID.randomUUID(),
                            newKey());

                    // then: 같은 트랜잭션에서 수집하면 이 행이 보임
                    assertThat(registry.get("opstalk.outbox.unpublished").gauge().value())
                            .isGreaterThanOrEqualTo(1);
                    assertThat(registry.get("opstalk.outbox.oldest.age").gauge().value())
                            .isGreaterThanOrEqualTo(90);
                    status.setRollbackOnly();
                });
    }

    @Test
    void DB_에_닿지_못하면_수집을_막지_않고_NaN_을_낸다() {
        // given: 열려 있지 않은 포트의 DB
        SimpleDriverDataSource unreachable =
                new SimpleDriverDataSource(
                        new org.postgresql.Driver(), "jdbc:postgresql://localhost:1/none");
        OutboxMetrics metrics = new OutboxMetrics(new JdbcTemplate(unreachable), Clock.systemUTC());

        // when
        MeterRegistry registry = new SimpleMeterRegistry();
        metrics.bindTo(registry);

        // then
        assertThat(registry.get("opstalk.outbox.unpublished").gauge().value()).isNaN();
        assertThat(registry.get("opstalk.outbox.oldest.age").gauge().value()).isNaN();
    }
}
