package com.opstalk.common.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code opstalk.idempotency.enabled=true} 인 서비스(idempotency_record 테이블이 있는 주문·재고·에이전트)에 {@link
 * IdempotencyExecutor} 와 정리 스케줄러를 등록합니다.
 */
@AutoConfiguration
@ConditionalOnClass(JdbcTemplate.class)
@ConditionalOnProperty(prefix = "opstalk.idempotency", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(IdempotencyProperties.class)
@EnableScheduling
public class IdempotencyAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public IdempotencyExecutor idempotencyExecutor(
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            IdempotencyProperties properties) {
        return new IdempotencyExecutor(
                jdbc, objectMapper, new TransactionTemplate(transactionManager), properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public IdempotencyCleaner idempotencyCleaner(
            JdbcTemplate jdbc, ObjectProvider<Clock> clock, IdempotencyProperties properties) {
        return new IdempotencyCleaner(jdbc, clock.getIfAvailable(Clock::systemUTC), properties);
    }
}
