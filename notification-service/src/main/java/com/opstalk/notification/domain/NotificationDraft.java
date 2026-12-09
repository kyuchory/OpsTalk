package com.opstalk.notification.domain;

/** 이벤트에서 뽑은 알림 내용. 저장 전 값 */
public record NotificationDraft(
        NotificationLevel level, Long orderId, String sku, String message) {}
