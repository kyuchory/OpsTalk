package com.opstalk.common.outbox;

import java.sql.Timestamp;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

/** 발행이 끝난 지 {@code retention}(기본 7일)이 지난 outbox 행을 지웁니다 (docs/07 8.2). 미발행 행은 지우지 않습니다. */
public class OutboxCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxCleanupScheduler.class);

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final OutboxProperties properties;

    public OutboxCleanupScheduler(JdbcTemplate jdbc, Clock clock, OutboxProperties properties) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.properties = properties;
    }

    @Scheduled(cron = "${opstalk.outbox.cleanup-cron:0 0 4 * * *}")
    public void cleanup() {
        try {
            int deleted = deletePublishedBefore();
            log.info("발행 완료 outbox 정리 deleted={}", deleted);
        } catch (Exception e) {
            // 스케줄러 경계: 실패해도 다음 날 다시 시도
            log.error("outbox 정리 실패", e);
        }
    }

    /**
     * @return 지운 행 수
     */
    public int deletePublishedBefore() {
        Timestamp limit = Timestamp.from(clock.instant().minus(properties.retention()));
        return jdbc.update("DELETE FROM outbox WHERE published_at < ?", limit);
    }
}
