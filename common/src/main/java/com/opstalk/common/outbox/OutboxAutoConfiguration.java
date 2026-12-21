package com.opstalk.common.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventAutoConfiguration;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code opstalk.outbox.enabled: true} 인 서비스(주문·재고)에 Outbox 기록·발행·정리를 붙입니다.
 *
 * <p>서비스는 이 설정과 Flyway 의 outbox 테이블(docs/ddl/common-tables.sql)만 준비하면 됩니다.
 */
@AutoConfiguration(
        after = {
            JdbcTemplateAutoConfiguration.class,
            TransactionAutoConfiguration.class,
            KafkaAutoConfiguration.class,
            EventAutoConfiguration.class
        })
@ConditionalOnClass({JdbcTemplate.class, KafkaTemplate.class})
@ConditionalOnProperty(prefix = "opstalk.outbox", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(OutboxProperties.class)
@EnableScheduling
public class OutboxAutoConfiguration {

    @Bean
    @ConditionalOnBean(JdbcTemplate.class)
    @ConditionalOnMissingBean
    public OutboxAppender outboxAppender(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            ObjectProvider<EnvelopeReader> envelopeReader,
            ObjectProvider<Clock> clock) {
        return new OutboxAppender(
                jdbcTemplate,
                envelopeReader(envelopeReader, objectMapper),
                objectMapper,
                clock(clock));
    }

    @Bean
    @ConditionalOnBean({JdbcTemplate.class, KafkaTemplate.class, TransactionTemplate.class})
    @ConditionalOnMissingBean
    public OutboxRelay outboxRelay(
            JdbcTemplate jdbcTemplate,
            KafkaTemplate<String, String> kafkaTemplate,
            TransactionTemplate transactionTemplate,
            ObjectMapper objectMapper,
            ObjectProvider<EnvelopeReader> envelopeReader,
            OutboxProperties properties) {
        return new OutboxRelay(
                jdbcTemplate,
                kafkaTemplate,
                transactionTemplate,
                envelopeReader(envelopeReader, objectMapper),
                properties);
    }

    @Bean
    @ConditionalOnBean(JdbcTemplate.class)
    @ConditionalOnMissingBean
    public OutboxCleanupScheduler outboxCleanupScheduler(
            JdbcTemplate jdbcTemplate, ObjectProvider<Clock> clock, OutboxProperties properties) {
        return new OutboxCleanupScheduler(jdbcTemplate, clock(clock), properties);
    }

    /** Micrometer 가 있는 서비스(Actuator)에만: 미발행 outbox 지표. Spring Boot 가 MeterBinder 빈을 레지스트리에 연결함 */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "io.micrometer.core.instrument.binder.MeterBinder")
    static class MetricsConfiguration {

        @Bean
        @ConditionalOnBean(JdbcTemplate.class)
        @ConditionalOnMissingBean
        public OutboxMetrics outboxMetrics(JdbcTemplate jdbcTemplate, ObjectProvider<Clock> clock) {
            return new OutboxMetrics(jdbcTemplate, clock(clock));
        }
    }

    // 서비스가 Clock 빈을 두면 그것을 씀 (테스트에서 시각 고정, docs/14 3.2)
    private static Clock clock(ObjectProvider<Clock> clock) {
        return clock.getIfAvailable(Clock::systemUTC);
    }

    private static EnvelopeReader envelopeReader(
            ObjectProvider<EnvelopeReader> envelopeReader, ObjectMapper objectMapper) {
        return envelopeReader.getIfAvailable(() -> new EnvelopeReader(objectMapper));
    }
}
