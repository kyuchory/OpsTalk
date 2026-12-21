package com.opstalk.gateway.auth;

import com.opstalk.common.web.ErrorCode;
import com.opstalk.common.web.OperatorContext;
import com.opstalk.gateway.web.ErrorResponseWriter;
import com.opstalk.gateway.web.TraceIdWebFilter;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpCookie;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * 모든 요청의 인증 (docs/06 1.2). 라우팅(서비스로 전달)과 Gateway 자체 API 모두에 적용됩니다.
 *
 * <ol>
 *   <li>밖에서 들어온 {@code X-Operator-Id} 는 무조건 지웁니다. 위조 방지
 *   <li>로그인이 필요 없는 경로면 그대로 통과
 *   <li>{@code ACCESS_TOKEN} 쿠키의 JWT 를 검증합니다. 없거나 틀리면 401 {@code UNAUTHENTICATED}
 *   <li>JWT 의 운영자 ID 를 {@code X-Operator-Id} 로 설정하고, 토큰이 든 Cookie 헤더는 서비스로 넘기지 않습니다
 * </ol>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10) // TraceIdWebFilter 다음 (401 응답에도 traceId)
@RequiredArgsConstructor
public class AuthenticationWebFilter implements WebFilter {

    static final String OPERATOR_ATTR = AuthenticationWebFilter.class.getName() + ".operator";

    /** 로그인 없이 부를 수 있는 경로 */
    private static final Set<String> PUBLIC_PATHS =
            Set.of("/api/auth/login", "/api/auth/logout", "/api/health");

    private final JwtTokens tokens;
    private final ErrorResponseWriter errorWriter;

    /** 인증된 요청에서 운영자 꺼내기 (Gateway 자체 API 용) */
    static LoginOperator operator(ServerWebExchange exchange) {
        return exchange.getRequiredAttribute(OPERATOR_ATTR);
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        HttpCookie cookie = request.getCookies().getFirst(AuthController.COOKIE);
        ServerHttpRequest.Builder forwarded =
                request.mutate().headers(h -> h.remove(OperatorContext.HEADER));

        if (isPublic(request.getPath().value())) {
            return chain.filter(exchange.mutate().request(forwarded.build()).build());
        }

        Optional<LoginOperator> operator =
                cookie == null ? Optional.empty() : tokens.verify(cookie.getValue());
        if (operator.isEmpty()) {
            return errorWriter.write(exchange, ErrorCode.UNAUTHENTICATED);
        }

        LoginOperator op = operator.get();
        ServerWebExchange authenticated =
                exchange.mutate()
                        .request(
                                forwarded
                                        .headers(
                                                h -> {
                                                    h.set(
                                                            OperatorContext.HEADER,
                                                            String.valueOf(op.operatorId()));
                                                    h.remove(HttpHeaders.COOKIE);
                                                })
                                        .build())
                        .build();
        authenticated.getAttributes().put(OPERATOR_ATTR, op);
        TraceIdWebFilter.setOperatorId(authenticated, op.operatorId());
        return chain.filter(authenticated);
    }

    private static boolean isPublic(String path) {
        return PUBLIC_PATHS.contains(path) || path.startsWith("/actuator/");
    }
}
