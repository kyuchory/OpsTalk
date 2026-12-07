package com.opstalk.gateway.web;

import com.opstalk.common.trace.TraceContext;
import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import com.opstalk.common.web.ErrorCodes;
import com.opstalk.common.web.ErrorResponse;
import java.net.ConnectException;
import java.net.UnknownHostException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Gateway 의 모든 에러를 docs/06 1.3 형식으로. 기본 처리기(Spring Boot 의 whitelabel JSON)보다 먼저 실행됩니다.
 *
 * <ul>
 *   <li>업무 예외(로그인 실패 등) → 그 코드
 *   <li>없는 경로·잘못된 요청 → 상태에 맞는 코드 (404 NOT_FOUND 등)
 *   <li>서비스가 꺼져 연결이 안 됨 (연결 거부, Docker 에서 컨테이너가 없어 이름을 못 찾음) → 503 INTERNAL_ERROR
 * </ul>
 */
@Slf4j
@Component
@Order(-2) // DefaultErrorWebExceptionHandler(-1) 보다 먼저
@RequiredArgsConstructor
public class GatewayErrorHandler implements ErrorWebExceptionHandler {

    private final ErrorResponseWriter writer;

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        if (exchange.getResponse().isCommitted()) {
            return Mono.error(ex);
        }
        String traceId = TraceIdWebFilter.traceId(exchange);

        if (ex instanceof BusinessException b) {
            return writer.write(
                    exchange,
                    b.getErrorCode().httpStatus(),
                    ErrorResponse.of(b.getErrorCode(), b.getMessage(), traceId, b.getDetails()));
        }
        if (ex instanceof ResponseStatusException r && !isConnectFailure(ex)) {
            int status = r.getStatusCode().value();
            ErrorCode code = ErrorCodes.fromHttpStatus(status);
            if (status >= 500) {
                logError(traceId, exchange, ex);
            }
            return writer.write(exchange, status, ErrorResponse.of(code, traceId));
        }
        if (isConnectFailure(ex)) {
            try (var ignored = TraceContext.open(traceId)) {
                log.warn("서비스 연결 실패 path={} cause={}", path(exchange), ex.toString());
            }
            return writer.write(
                    exchange,
                    503,
                    ErrorResponse.of(
                            ErrorCode.INTERNAL_ERROR,
                            "서비스에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.",
                            traceId,
                            null));
        }
        logError(traceId, exchange, ex);
        return writer.write(exchange, 500, ErrorResponse.of(ErrorCode.INTERNAL_ERROR, traceId));
    }

    private static boolean isConnectFailure(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof ConnectException || t instanceof UnknownHostException) {
                return true;
            }
        }
        return false;
    }

    private static void logError(String traceId, ServerWebExchange exchange, Throwable ex) {
        try (var ignored = TraceContext.open(traceId)) {
            log.error("Gateway 처리 실패 path={}", path(exchange), ex);
        }
    }

    private static String path(ServerWebExchange exchange) {
        return exchange.getRequest().getPath().value();
    }
}
