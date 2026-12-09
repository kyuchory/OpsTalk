package com.opstalk.notification.application.view;

import com.opstalk.notification.domain.Notification;
import com.opstalk.notification.domain.NotificationLevel;
import java.time.Instant;

/** 화면에 보내는 알림 (SSE data, 목록 응답 공통 모양, docs/06 5장) */
public record NotificationView(
        long id,
        NotificationLevel level,
        String eventType,
        Long orderId,
        String sku,
        String message,
        Instant createdAt) {

    public static NotificationView from(Notification n) {
        return new NotificationView(
                n.getId(),
                n.getLevel(),
                n.getEventType(),
                n.getOrderId(),
                n.getSku(),
                n.getMessage(),
                n.getCreatedAt());
    }
}
