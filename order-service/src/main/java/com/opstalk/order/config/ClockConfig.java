package com.opstalk.order.config;

import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 현재 시각은 주입받은 Clock 으로 (docs/14 3.2). 테스트에서 고정 시각으로 바꿀 수 있게 */
@Configuration
public class ClockConfig {

    /**
     * 마이크로초 단위로 자른 UTC 시계. PostgreSQL {@code TIMESTAMPTZ} 가 마이크로초까지만 저장하므로, 자르지 않으면 Linux(나노초 시계)에서
     * API 응답·이벤트의 시각과 DB 에서 다시 읽은 시각이 달라집니다.
     */
    @Bean
    public Clock clock() {
        return Clock.tick(Clock.systemUTC(), Duration.of(1, ChronoUnit.MICROS));
    }
}
