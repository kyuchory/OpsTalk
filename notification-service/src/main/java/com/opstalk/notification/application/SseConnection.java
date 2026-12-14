package com.opstalk.notification.application;

import com.opstalk.notification.application.view.NotificationView;
import java.io.IOException;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 화면 하나의 SSE 연결. 마지막으로 보낸 id 를 기억해, 재전송과 실시간 전송이 겹쳐도 같은 알림을 두 번 보내지 않습니다.
 *
 * <p>리스너가 한 스레드에서 차례로 저장·커밋하므로 알림은 id 순서로 도착합니다. 그래서 "보낸 id 이하면 건너뜀"으로 충분합니다.
 */
final class SseConnection {

    static final String EVENT_NAME = "notification";

    private final SseEmitter emitter;
    private long lastSentId;

    SseConnection(SseEmitter emitter, long lastSentId) {
        this.emitter = emitter;
        this.lastSentId = lastSentId;
    }

    SseEmitter emitter() {
        return emitter;
    }

    /** 놓친 알림을 차례로 보냄. 도중에 들어온 실시간 알림은 이 메서드가 끝날 때까지 기다림 */
    synchronized boolean replay(List<NotificationView> missed) {
        for (NotificationView n : missed) {
            if (!send(n)) {
                return false;
            }
        }
        return true;
    }

    /**
     * @return 보냈거나 이미 보낸 알림이면 true, 연결이 끊겼으면 false
     */
    synchronized boolean send(NotificationView n) {
        if (n.id() <= lastSentId) {
            return true;
        }
        try {
            emitter.send(
                    SseEmitter.event()
                            .id(String.valueOf(n.id()))
                            .name(EVENT_NAME)
                            .data(n, MediaType.APPLICATION_JSON));
            lastSentId = n.id();
            return true;
        } catch (IOException | IllegalStateException e) {
            return false; // 브라우저가 닫힘. 호출 측이 연결 목록에서 뺌
        }
    }

    /** 서버가 연결을 닫음 (종료 시). 이미 끊긴 연결이면 무시 */
    synchronized void close() {
        try {
            emitter.complete();
        } catch (IllegalStateException e) {
            // 이미 완료됨
        }
    }

    /** SSE 주석(": ...") 한 줄. 화면에는 이벤트로 오지 않음 */
    synchronized boolean comment(String text) {
        try {
            emitter.send(SseEmitter.event().comment(text));
            return true;
        } catch (IOException | IllegalStateException e) {
            return false;
        }
    }
}
