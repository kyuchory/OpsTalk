package com.opstalk.notification.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 알림 SSE 설정 (docs/06 5장).
 *
 * @param streamTimeout 연결 유지 시간. 지나면 서버가 끊고 브라우저가 자동 재연결
 * @param heartbeatInterval 프록시 타임아웃을 막는 하트비트 주석 주기
 * @param replayLimit 재연결·최초 조회 때 돌려주는 최근 알림 최대 개수
 */
@ConfigurationProperties("notification")
public record NotificationProperties(
        @DefaultValue("PT30M") Duration streamTimeout,
        @DefaultValue("PT25S") Duration heartbeatInterval,
        @DefaultValue("100") int replayLimit) {}
