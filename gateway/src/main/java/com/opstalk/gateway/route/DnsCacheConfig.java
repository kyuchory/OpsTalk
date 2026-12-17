package com.opstalk.gateway.route;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 서비스 주소(DNS)를 기억하는 시간 (docs/11 1장).
 *
 * <p>컨테이너를 껐다 켜면 IP 가 바뀔 수 있는데, Docker DNS 는 TTL 을 600초로 알려 줍니다. 그대로 따르면 서비스가 복구돼도 최대 10분 동안 예전 IP
 * 로 연결해 503 이 나므로 짧게 제한합니다.
 */
@Configuration
public class DnsCacheConfig {

    @Bean
    HttpClientCustomizer dnsCacheTtl(@Value("${services.dns-cache-ttl}") Duration ttl) {
        return httpClient -> httpClient.resolver(spec -> spec.cacheMaxTimeToLive(ttl));
    }
}
