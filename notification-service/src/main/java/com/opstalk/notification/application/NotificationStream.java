package com.opstalk.notification.application;

import com.opstalk.notification.application.NotificationService.NotificationSaved;
import com.opstalk.notification.application.view.NotificationView;
import com.opstalk.notification.config.NotificationProperties;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 접속 중인 화면들의 SSE 연결 관리 (docs/06 5장). 알림은 운영자 구분 없이 모두에게 보냅니다.
 *
 * <ul>
 *   <li>연결: {@code streamTimeout}(30분) 뒤 서버가 끊음 → 브라우저 EventSource 가 자동 재연결
 *   <li>재연결: {@code Last-Event-ID} 이후 알림(최신 {@code replayLimit} 개)을 먼저 보냄
 *   <li>하트비트: {@code heartbeatInterval}(25초)마다 주석 → 프록시 유휴 타임아웃 방지
 * </ul>
 *
 * 서버를 여러 대 띄우면 연결은 서버마다 따로지만, 알림 서비스는 컨슈머 그룹으로 이벤트를 나눠 받으므로 한 서버에만 알림이 생깁니다. 이 프로젝트는 알림 서비스를 한 대로
 * 운영합니다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationStream {

    private final NotificationService notificationService;
    private final NotificationProperties properties;
    private final Set<SseConnection> connections = ConcurrentHashMap.newKeySet();

    /**
     * @param lastEventId 브라우저가 재연결 때 보내는 마지막 알림 id. 처음 연결이면 null (화면이 목록 API 로 먼저 채움, docs/10 6장)
     */
    public SseEmitter connect(Long lastEventId) {
        SseEmitter emitter = new SseEmitter(properties.streamTimeout().toMillis());
        SseConnection connection =
                new SseConnection(emitter, lastEventId == null ? 0 : lastEventId);
        emitter.onCompletion(() -> connections.remove(connection));
        emitter.onTimeout(() -> connections.remove(connection));
        emitter.onError(e -> connections.remove(connection));

        // 먼저 등록해야 재전송 조회와 실시간 전송 사이에 생긴 알림을 놓치지 않음 (중복은 SseConnection 이 거름)
        connections.add(connection);
        boolean open = connection.comment("connected"); // 응답 헤더를 바로 보내 화면이 연결됨을 알게 함
        if (open && lastEventId != null) {
            List<NotificationView> missed =
                    notificationService.findAfter(lastEventId, properties.replayLimit());
            open = connection.replay(missed);
            log.info("SSE 재연결 lastEventId={} 재전송={}", lastEventId, missed.size());
        }
        if (!open) {
            connections.remove(connection);
        }
        return emitter;
    }

    /** 커밋된 알림을 모든 연결에 보냄 */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSaved(NotificationSaved saved) {
        connections.removeIf(c -> !c.send(saved.notification()));
    }

    /** 하트비트. 끊긴 연결은 여기서 정리됨 */
    public void heartbeat() {
        connections.removeIf(c -> !c.comment("ping"));
    }

    /**
     * 서버 종료가 시작되면(ContextClosedEvent: 웹 서버 graceful shutdown 보다 먼저) 열린 SSE 를 모두 닫습니다. 닫지 않으면
     * graceful shutdown 이 "처리 중인 요청"으로 보고 최대 30초를 기다려, {@code docker stop}(기본 10초)이 강제 종료하게 됩니다.
     * 브라우저는 서버가 다시 뜨면 재연결합니다.
     */
    @EventListener(ContextClosedEvent.class)
    public void closeAll() {
        int count = connections.size();
        connections.forEach(SseConnection::close);
        connections.clear();
        if (count > 0) {
            log.info("종료: SSE 연결 {}개 닫음", count);
        }
    }

    /** 현재 연결 수 (테스트·모니터링용) */
    public int connectionCount() {
        return connections.size();
    }
}
