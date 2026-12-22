package com.opstalk.notification.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.opstalk.notification.application.view.NotificationView;
import com.opstalk.notification.domain.NotificationLevel;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 알림이 id 순서로 오지 않아도(리스너 동시성 3) 빠지거나 두 번 가지 않는지 */
class SseConnectionTest {

    /** 보낸 이벤트의 id 를 모으는 emitter */
    static class RecordingEmitter extends SseEmitter {
        final List<Long> sentIds = new ArrayList<>();

        @Override
        public void send(SseEventBuilder builder) {
            builder.build().stream()
                    .map(d -> String.valueOf(d.getData()))
                    .filter(text -> text.startsWith("id:"))
                    .forEach(
                            text ->
                                    sentIds.add(
                                            Long.parseLong(
                                                    text.substring(3)
                                                            .lines()
                                                            .findFirst()
                                                            .orElseThrow()
                                                            .trim())));
        }
    }

    private final RecordingEmitter emitter = new RecordingEmitter();
    private final SseConnection connection = new SseConnection(emitter);

    @Test
    void 늦게_커밋된_작은_id_도_보낸다() {
        connection.send(notification(40));
        connection.send(notification(38));
        connection.send(notification(39));

        assertThat(emitter.sentIds).containsExactly(40L, 38L, 39L);
    }

    @Test
    void 이미_보낸_알림은_다시_보내지_않는다() {
        connection.send(notification(40));
        connection.send(notification(38));

        connection.replay(List.of(notification(38), notification(39), notification(40)));

        assertThat(emitter.sentIds).containsExactly(40L, 38L, 39L);
    }

    @Test
    void 기억하는_id_수는_한도를_넘지_않고_오래된_것부터_잊는다() {
        LongStream.rangeClosed(1, SseConnection.SENT_IDS_LIMIT + 1)
                .forEach(id -> connection.send(notification(id)));
        emitter.sentIds.clear();

        connection.send(notification(1)); // 잊음 → 다시 보냄 (화면은 id 로 한 번만 담음)
        connection.send(notification(SseConnection.SENT_IDS_LIMIT + 1)); // 최근 것은 기억 → 건너뜀

        assertThat(emitter.sentIds).containsExactly(1L);
    }

    private static NotificationView notification(long id) {
        return new NotificationView(
                id,
                NotificationLevel.SUCCESS,
                "OrderConfirmed",
                id,
                "A-100",
                "주문 " + id + " 확정",
                Instant.EPOCH);
    }
}
