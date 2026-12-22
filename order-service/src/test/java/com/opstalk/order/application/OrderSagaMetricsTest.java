package com.opstalk.order.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Saga 시간 히스토그램은 30초(Micrometer 기본)가 아니라 5분까지 구간을 나눈다 (docs/performance.md 6장). */
class OrderSagaMetricsTest {

    @Test
    void 히스토그램_구간은_5분까지_나뉜다() {
        // given: 타이머를 만들 때 넘긴 분포 설정을 붙잡아 둔다
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AtomicReference<DistributionStatisticConfig> captured = new AtomicReference<>();
        registry.config()
                .meterFilter(
                        new MeterFilter() {
                            @Override
                            public DistributionStatisticConfig configure(
                                    Meter.Id id, DistributionStatisticConfig config) {
                                if (id.getName().equals("opstalk.order.saga")) {
                                    captured.set(config);
                                }
                                return config;
                            }
                        });

        // when
        OrderSagaMetrics metrics = new OrderSagaMetrics(registry);
        Instant now = Instant.parse("2026-12-22T00:00:00Z");
        metrics.confirmedAfterCommit(now.minusSeconds(90), now); // 트랜잭션 밖이라 바로 기록

        // then
        DistributionStatisticConfig config = captured.get();
        assertThat(config.isPercentileHistogram()).isTrue();
        assertThat(config.getMaximumExpectedValueAsDouble())
                .isEqualTo((double) Duration.ofMinutes(5).toNanos());
        assertThat(
                        registry.get("opstalk.order.saga")
                                .tag("result", "confirmed")
                                .timer()
                                .max(TimeUnit.SECONDS))
                .isEqualTo(90.0);
    }
}
