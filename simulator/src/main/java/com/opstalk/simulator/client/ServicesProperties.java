package com.opstalk.simulator.client;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 시뮬레이터가 부르는 원본 서비스 주소 (application.yml {@code services.*}) */
@ConfigurationProperties("services")
public record ServicesProperties(
        String orderUrl, String stockUrl, Duration connectTimeout, Duration readTimeout) {

    public ServicesProperties {
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(2) : connectTimeout;
        readTimeout = readTimeout == null ? Duration.ofSeconds(5) : readTimeout;
    }
}
