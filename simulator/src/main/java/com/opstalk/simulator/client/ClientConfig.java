package com.opstalk.simulator.client;

import com.opstalk.common.trace.TraceContext;
import java.net.http.HttpClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** 주문·재고 서비스 호출용 RestClient. 현재 traceId 를 {@code X-Trace-Id} 로 넘겨 로그를 이어 줍니다 (docs/06 1.2). */
@Configuration
@EnableConfigurationProperties(ServicesProperties.class)
class ClientConfig {

    @Bean
    RestClient orderRestClient(RestClient.Builder builder, ServicesProperties services) {
        return build(builder, services, services.orderUrl());
    }

    @Bean
    RestClient stockRestClient(RestClient.Builder builder, ServicesProperties services) {
        return build(builder, services, services.stockUrl());
    }

    private static RestClient build(
            RestClient.Builder builder, ServicesProperties services, String baseUrl) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(services.connectTimeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(services.readTimeout());
        return builder.clone()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .requestInterceptor(forwardTraceId())
                .build();
    }

    private static ClientHttpRequestInterceptor forwardTraceId() {
        return (request, body, execution) -> {
            String traceId = TraceContext.currentTraceId();
            if (traceId != null) {
                request.getHeaders().set(TraceContext.HEADER, traceId);
            }
            return execution.execute(request, body);
        };
    }
}
