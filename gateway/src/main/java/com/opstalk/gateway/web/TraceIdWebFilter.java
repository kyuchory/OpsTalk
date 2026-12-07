package com.opstalk.gateway.web;

import com.opstalk.common.trace.TraceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * 요청마다 traceId 를 정해 서비스로 넘기고 응답 헤더에도 싣습니다 (docs/06 1.2).
 *
 * <p>들어온 {@code X-Trace-Id} 가 형식에 맞으면 이어 쓰고, 없거나 이상하면 새로 만듭니다 (서비스의 TraceIdFilter 와 같은 규칙). 요청이 끝나면
 * 접근 로그 한 줄을 남깁니다. WebFlux 는 스레드가 바뀌므로 MDC 는 로그를 찍는 순간에만 엽니다.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdWebFilter implements WebFilter {

    static final String TRACE_ID_ATTR = TraceIdWebFilter.class.getName() + ".traceId";
    private static final String OPERATOR_ID_ATTR = TraceIdWebFilter.class.getName() + ".operatorId";

    public static String traceId(ServerWebExchange exchange) {
        return exchange.getAttribute(TRACE_ID_ATTR);
    }

    /** 접근 로그에 운영자를 남기기 위해 인증 필터가 호출 */
    public static void setOperatorId(ServerWebExchange exchange, long operatorId) {
        exchange.getAttributes().put(OPERATOR_ID_ATTR, operatorId);
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String incoming = exchange.getRequest().getHeaders().getFirst(TraceContext.HEADER);
        String traceId = TraceContext.isValid(incoming) ? incoming : TraceContext.newTraceId();

        ServerHttpRequest request =
                exchange.getRequest()
                        .mutate()
                        .headers(h -> h.set(TraceContext.HEADER, traceId))
                        .build();
        ServerWebExchange traced = exchange.mutate().request(request).build();
        traced.getAttributes().put(TRACE_ID_ATTR, traceId);
        traced.getResponse().getHeaders().set(TraceContext.HEADER, traceId);

        long startNanos = System.nanoTime();
        return chain.filter(traced).doFinally(signal -> accessLog(traced, traceId, startNanos));
    }

    private static void accessLog(ServerWebExchange exchange, String traceId, long startNanos) {
        String path = exchange.getRequest().getPath().value();
        if (path.startsWith("/actuator/")) {
            return; // Docker healthcheck 가 몇 초마다 부름
        }
        HttpStatusCode status = exchange.getResponse().getStatusCode();
        try (var ignored = TraceContext.open(traceId)) {
            log.info(
                    "{} {} → {} ({}ms) operatorId={}",
                    exchange.getRequest().getMethod(),
                    path,
                    status == null ? "-" : status.value(),
                    (System.nanoTime() - startNanos) / 1_000_000,
                    exchange.getAttributeOrDefault(OPERATOR_ID_ATTR, "-"));
        }
    }
}
