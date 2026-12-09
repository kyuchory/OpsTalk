package com.opstalk.notification.application;

import static com.opstalk.common.event.EventFixtures.duplicateOf;
import static com.opstalk.common.event.EventFixtures.orderConfirmed;
import static com.opstalk.common.event.EventFixtures.stockReserved;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.EventFixtures;
import com.opstalk.common.event.Snapshot;
import com.opstalk.common.event.Topics;
import com.opstalk.notification.TestContainers;
import com.opstalk.notification.application.view.NotificationView;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 이벤트 → 알림 저장 (docs/12 17). 이벤트는 EventFixtures 로 만든 가짜 (docs/13 7장) */
@SpringBootTest
@Import(TestContainers.class)
@ActiveProfiles("test")
class NotificationIntegrationTest {

    @Autowired NotificationService notificationService;
    @Autowired JdbcTemplate jdbc;
    @Autowired KafkaTemplate<String, String> kafka;

    @BeforeEach
    void clear() {
        jdbc.update("DELETE FROM notification");
        jdbc.update("DELETE FROM processed_events");
    }

    @Test
    void Kafka로_받은_이벤트가_알림으로_저장된다() {
        // given
        EventEnvelope confirmed = orderConfirmed(1023, "A-100", 30);

        // when: 실제 리스너 경로
        kafka.send(Topics.ORDER_EVENTS, "1023", EventFixtures.toJson(confirmed));

        // then
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(
                        () ->
                                assertThat(messagesOf(confirmed))
                                        .containsExactly("OO상사 주문 1023 (A-100 30개) 확정"));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT trace_id FROM notification WHERE event_id = ?",
                                String.class,
                                confirmed.eventId()))
                .isEqualTo(EventFixtures.TRACE_ID);
    }

    @Test
    void 같은_이벤트를_두_번_받아도_알림은_1개다() {
        // given
        EventEnvelope confirmed = orderConfirmed(1023, "A-100", 30);

        // when
        boolean first = notificationService.handle(confirmed);
        boolean second = notificationService.handle(duplicateOf(confirmed));

        // then (docs/13 S12)
        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(messagesOf(confirmed)).hasSize(1);
    }

    @Test
    void 알림_대상이_아닌_이벤트는_처리_기록만_남긴다() {
        // given
        EventEnvelope reserved = stockReserved(1023, "A-100", 30, Snapshot.of(100, 30, 4));

        // when
        boolean created = notificationService.handle(reserved);

        // then
        assertThat(created).isFalse();
        assertThat(count("notification")).isZero();
        assertThat(count("processed_events")).isEqualTo(1);
    }

    @Test
    void afterId_이후_알림_중_최신_limit개를_오래된_순으로_준다() {
        // given: 알림 5개
        List<Long> ids =
                IntStream.rangeClosed(1, 5)
                        .mapToObj(i -> save(orderConfirmed(1000 + i, "A-100", i)))
                        .toList();

        // when
        List<NotificationView> afterFirst = notificationService.findAfter(ids.get(0), 50);
        List<NotificationView> latestTwo = notificationService.findAfter(0, 2);

        // then: 최초 진입(afterId=0)은 가장 오래된 것이 아니라 최근 것
        assertThat(afterFirst)
                .extracting(NotificationView::id)
                .containsExactlyElementsOf(ids.subList(1, 5));
        assertThat(latestTwo)
                .extracting(NotificationView::id)
                .containsExactly(ids.get(3), ids.get(4));
    }

    private long save(EventEnvelope e) {
        notificationService.handle(e);
        return jdbc.queryForObject(
                "SELECT id FROM notification WHERE event_id = ?", Long.class, e.eventId());
    }

    private List<String> messagesOf(EventEnvelope e) {
        return jdbc.queryForList(
                "SELECT message FROM notification WHERE event_id = ?", String.class, e.eventId());
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }
}
