package com.opstalk.simulator.burst;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class BurstSchedulerConfig {

    /** 주문 보내기 예약용. 종료 시 남은 예약은 버림 (destroyMethod=shutdownNow) */
    @Bean(destroyMethod = "shutdownNow")
    ScheduledExecutorService burstScheduler() {
        AtomicInteger seq = new AtomicInteger();
        return Executors.newScheduledThreadPool(
                2,
                r -> {
                    Thread t = new Thread(r, "burst-" + seq.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                });
    }
}
