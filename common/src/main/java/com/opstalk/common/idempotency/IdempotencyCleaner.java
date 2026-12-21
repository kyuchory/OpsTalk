package com.opstalk.common.idempotency;

import java.sql.Timestamp;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

/** 보관 기간(기본 24시간)이 지난 멱등성 기록을 지웁니다. 여러 인스턴스가 함께 돌아도 안전합니다(같은 행을 지울 뿐). */
public class IdempotencyCleaner {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyCleaner.class);

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final IdempotencyProperties properties;

    public IdempotencyCleaner(JdbcTemplate jdbc, Clock clock, IdempotencyProperties properties) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.properties = properties;
    }

    @Scheduled(
            fixedDelayString = "${opstalk.idempotency.cleanup-interval:1h}",
            initialDelayString = "${opstalk.idempotency.cleanup-interval:1h}")
    public void cleanUp() {
        try {
            int deleted = deleteExpired();
            if (deleted > 0) {
                log.info("멱등성 기록 정리 deleted={}", deleted);
            }
        } catch (RuntimeException e) {
            // 스케줄러 경계: 다음 주기에 다시 시도 (docs/14 4장)
            log.error("멱등성 기록 정리 실패", e);
        }
    }

    /**
     * @return 지운 행 수
     */
    public int deleteExpired() {
        Timestamp cutoff = Timestamp.from(clock.instant().minus(properties.retention()));
        return jdbc.update("DELETE FROM idempotency_record WHERE created_at < ?", cutoff);
    }
}
