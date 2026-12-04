package com.opstalk.common.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.opstalk.common.IntegrationTestBase;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 발행이 끝난 지 7일 지난 행만 지우고, 미발행 행은 남긴다 (docs/07 8.2). */
class OutboxCleanupSchedulerIntegrationTest extends IntegrationTestBase {

    @Autowired OutboxCleanupScheduler cleanupScheduler;

    @Test
    void 발행_후_7일이_지난_행만_지운다() {
        // given
        String key = newKey();
        insertRow(key, "old-published", "now() - interval '8 days'", "now() - interval '8 days'");
        insertRow(key, "recent-published", "now() - interval '1 day'", "now() - interval '1 day'");
        insertRow(key, "old-unpublished", "now() - interval '8 days'", "NULL");

        // when
        cleanupScheduler.deletePublishedBefore();

        // then
        List<String> remaining =
                jdbc.queryForList(
                        "SELECT event_type FROM outbox WHERE message_key = ? ORDER BY id",
                        String.class,
                        key);
        assertThat(remaining).containsExactly("recent-published", "old-unpublished");
    }

    private void insertRow(String key, String eventType, String createdAt, String publishedAt) {
        // 테스트 데이터: 시각을 SQL 식으로 넣기 위해 문자열로 조립 (값은 상수뿐)
        jdbc.update(
                "INSERT INTO outbox (event_id, event_type, topic, message_key, payload, created_at,"
                        + " published_at) VALUES (?, ?, 'order-events', ?, '{}'::jsonb, "
                        + createdAt
                        + ", "
                        + publishedAt
                        + ")",
                UUID.randomUUID(),
                eventType,
                key);
    }
}
