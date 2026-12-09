package com.opstalk.notification.application;

import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.inbox.InboxGuard;
import com.opstalk.notification.application.view.NotificationView;
import com.opstalk.notification.domain.Notification;
import com.opstalk.notification.domain.NotificationDraft;
import com.opstalk.notification.infra.NotificationRepository;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이벤트 → 알림 저장 (docs/05 8장). 커밋된 뒤에만 SSE 로 보냅니다({@link NotificationStream}). 저장이 롤백됐는데 화면에 알림이 뜨는 일을
 * 막기 위해서입니다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private final InboxGuard inbox;
    private final NotificationMessages messages;
    private final NotificationRepository notifications;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /**
     * @return 알림을 만들었으면 true. 중복이거나 알림 대상이 아닌 이벤트면 false (processed 기록만)
     */
    @Transactional
    public boolean handle(EventEnvelope e) {
        if (!inbox.tryMarkProcessed(e)) {
            return false; // 같은 이벤트 재전달 (docs/13 S12)
        }
        Optional<NotificationDraft> draft = messages.render(e);
        if (draft.isEmpty()) {
            return false;
        }
        Notification saved =
                notifications.save(
                        Notification.of(
                                e.eventId(),
                                e.eventType(),
                                draft.get(),
                                e.traceId(),
                                clock.instant()));
        events.publishEvent(new NotificationSaved(NotificationView.from(saved)));
        log.info(
                "알림 저장 id={} eventType={} message={}",
                saved.getId(),
                e.eventType(),
                saved.getMessage());
        return true;
    }

    /** afterId 보다 뒤의 알림 중 최신 limit 개를 id 오름차순으로 */
    @Transactional(readOnly = true)
    public List<NotificationView> findAfter(long afterId, int limit) {
        List<NotificationView> latest =
                notifications.findByIdGreaterThanOrderByIdDesc(afterId, Limit.of(limit)).stream()
                        .map(NotificationView::from)
                        .toList();
        return latest.reversed();
    }

    /** 커밋 후 SSE 전송용 내부 이벤트 */
    public record NotificationSaved(NotificationView notification) {}
}
