package com.opstalk.common.idempotency;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code opstalk.idempotency.*} 설정.
 *
 * @param enabled idempotency_record 테이블이 있는 서비스(주문·재고·에이전트)만 true
 * @param retention 이 시간이 지난 기록은 정리 (docs/07 7.1: 24시간)
 * @param cleanupInterval 정리 주기
 * @param lockTimeout 같은 키의 첫 요청이 끝나길 기다리는 최대 시간. 넘으면 409 IDEMPOTENCY_IN_PROGRESS
 */
@ConfigurationProperties("opstalk.idempotency")
public record IdempotencyProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("24h") Duration retention,
        @DefaultValue("1h") Duration cleanupInterval,
        @DefaultValue("10s") Duration lockTimeout) {}
