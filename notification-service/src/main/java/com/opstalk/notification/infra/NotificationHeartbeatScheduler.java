package com.opstalk.notification.infra;

import com.opstalk.notification.application.NotificationStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** SSE 하트비트 (docs/06 5장: 25초마다 {@code : ping}) */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationHeartbeatScheduler {

    private final NotificationStream notificationStream;

    @Scheduled(fixedDelayString = "${notification.heartbeat-interval:PT25S}")
    public void run() {
        try {
            notificationStream.heartbeat();
        } catch (Exception e) {
            log.error("SSE 하트비트 실패", e); // 스케줄러 경계 (docs/14)
        }
    }
}
