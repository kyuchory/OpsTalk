package com.opstalk.common.web;

import java.util.Map;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 요청한 운영자 ID. Gateway 가 JWT 에서 꺼내 {@value #HEADER} 헤더로 넘깁니다 (docs/06 1.2).
 *
 * <pre>{@code
 * orderCommandService.create(request.toCommand(), OperatorContext.current());
 * }</pre>
 *
 * HTTP 요청을 처리하는 스레드에서만 값이 있습니다. Kafka 리스너에서는 이벤트의 {@code operatorId} 를 씁니다.
 */
public final class OperatorContext {

    public static final String HEADER = "X-Operator-Id";

    private OperatorContext() {}

    /**
     * 현재 요청의 운영자 ID. 헤더가 없거나 요청 밖이면 null (시뮬레이터 등 시스템 호출).
     *
     * @throws InvalidOperatorIdException 헤더가 숫자가 아닐 때
     */
    public static Long current() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (!(attrs instanceof ServletRequestAttributes servlet)) {
            return null;
        }
        String value = servlet.getRequest().getHeader(HEADER);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            throw new InvalidOperatorIdException(value);
        }
    }

    /**
     * 운영자가 꼭 있어야 하는 작업용 (예: 확인 작업 확인·거절).
     *
     * @throws OperatorRequiredException 운영자 ID 가 없을 때 (401)
     */
    public static long require() {
        Long operatorId = current();
        if (operatorId == null) {
            throw new OperatorRequiredException();
        }
        return operatorId;
    }

    static class InvalidOperatorIdException extends BusinessException {
        InvalidOperatorIdException(String value) {
            super(
                    ErrorCode.VALIDATION_FAILED,
                    HEADER + " 헤더는 숫자여야 합니다.",
                    Map.of("header", HEADER, "value", value));
        }
    }

    static class OperatorRequiredException extends BusinessException {
        OperatorRequiredException() {
            super(ErrorCode.UNAUTHENTICATED);
        }
    }
}
