package com.opstalk.notification.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 알림 한 건 (docs/02 4장). 만든 뒤 바뀌지 않습니다. id 는 SSE 이벤트 id 로 씁니다. */
@Entity
@Table(name = "notification")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private UUID eventId;

    @Column(nullable = false, updatable = false)
    private String eventType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private NotificationLevel level;

    @Column(updatable = false)
    private Long orderId;

    @Column(updatable = false)
    private String sku;

    @Column(nullable = false, updatable = false)
    private String message;

    @Column(updatable = false)
    private String traceId;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    private Notification(
            UUID eventId,
            String eventType,
            NotificationLevel level,
            Long orderId,
            String sku,
            String message,
            String traceId,
            Instant createdAt) {
        this.eventId = eventId;
        this.eventType = eventType;
        this.level = level;
        this.orderId = orderId;
        this.sku = sku;
        this.message = message;
        this.traceId = traceId;
        this.createdAt = createdAt;
    }

    public static Notification of(
            UUID eventId,
            String eventType,
            NotificationDraft draft,
            String traceId,
            Instant createdAt) {
        return new Notification(
                eventId,
                eventType,
                draft.level(),
                draft.orderId(),
                draft.sku(),
                draft.message(),
                traceId,
                createdAt);
    }
}
