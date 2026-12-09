package com.opstalk.agent.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 확인 후 실행 설정 (docs/08 7장).
 *
 * @param ttl 제안 후 확인할 수 있는 시간. 지나면 EXPIRED
 * @param maxItems 카드 한 장의 최대 항목 수 (화면·LLM 토큰 부담)
 */
@ConfigurationProperties("agent.action")
public record ActionProperties(Duration ttl, int maxItems) {

    public ActionProperties {
        ttl = ttl == null ? Duration.ofMinutes(5) : ttl;
        maxItems = maxItems <= 0 ? 50 : maxItems;
    }
}
