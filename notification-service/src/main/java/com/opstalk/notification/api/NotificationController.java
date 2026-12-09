package com.opstalk.notification.api;

import com.opstalk.notification.api.response.NotificationResponse;
import com.opstalk.notification.application.NotificationService;
import com.opstalk.notification.application.NotificationStream;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 알림 API (docs/06 5장). Gateway 가 인증한 뒤 넘기므로 여기서는 운영자 구분 없이 같은 알림을 보여 줍니다. */
@RestController
@RequestMapping("/notifications")
@RequiredArgsConstructor
public class NotificationController {

    static final int MAX_LIMIT = 100;

    private final NotificationService notificationService;
    private final NotificationStream notificationStream;

    /** 실시간 알림. 재연결 시 브라우저가 {@code Last-Event-ID} 를 자동으로 보냄 */
    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(
            @RequestHeader(name = "Last-Event-ID", required = false) Long lastEventId) {
        return notificationStream.connect(lastEventId);
    }

    /** 놓친 알림. afterId 보다 뒤의 것 중 최신 limit 개를 id 오름차순으로 (최초 진입은 afterId=0) */
    @GetMapping
    public List<NotificationResponse> list(
            @RequestParam(defaultValue = "0") @Min(0) long afterId,
            @RequestParam(defaultValue = "50") @Min(1) @Max(MAX_LIMIT) int limit) {
        return notificationService.findAfter(afterId, limit).stream()
                .map(NotificationResponse::from)
                .toList();
    }
}
