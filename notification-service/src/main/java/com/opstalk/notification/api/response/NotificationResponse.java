package com.opstalk.notification.api.response;

import com.opstalk.notification.application.view.NotificationView;
import com.opstalk.notification.domain.NotificationLevel;
import java.time.Instant;

/** 알림 목록 응답 항목. SSE data 와 같은 모양 (docs/06 5장) */
public record NotificationResponse(
        long id,
        NotificationLevel level,
        String eventType,
        Long orderId,
        String sku,
        String message,
        Instant createdAt) {

    public static NotificationResponse from(NotificationView v) {
        return new NotificationResponse(
                v.id(), v.level(), v.eventType(), v.orderId(), v.sku(), v.message(), v.createdAt());
    }
}
