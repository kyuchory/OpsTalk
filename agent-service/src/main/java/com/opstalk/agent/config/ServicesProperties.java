package com.opstalk.agent.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 에이전트가 부르는 서비스 주소 (docs/11 3장).
 *
 * @param orderUrl 주문 서비스
 * @param stockUrl 재고 서비스
 * @param connectTimeout 연결 대기. 서비스가 꺼져 있으면 빨리 포기해야 답변이 늦어지지 않음
 * @param readTimeout 응답 대기
 */
@ConfigurationProperties("services")
public record ServicesProperties(
        String orderUrl, String stockUrl, Duration connectTimeout, Duration readTimeout) {

    public ServicesProperties {
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(2) : connectTimeout;
        readTimeout = readTimeout == null ? Duration.ofSeconds(5) : readTimeout;
    }
}
