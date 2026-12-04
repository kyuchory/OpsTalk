package com.opstalk.common.web;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 업무 예외의 부모 (docs/14 4장). 던지면 {@link GlobalExceptionHandler} 가 {@link ErrorResponse} 로 바꿉니다.
 *
 * <pre>{@code
 * public class OrderNotFoundException extends BusinessException {
 *     public OrderNotFoundException(Long orderId) {
 *         super(ErrorCode.ORDER_NOT_FOUND, "주문 %d을(를) 찾을 수 없습니다.".formatted(orderId),
 *               Map.of("orderId", orderId));
 *     }
 * }
 * }</pre>
 *
 * 메시지는 운영자가 읽는 한국어 문장입니다. 에이전트가 그대로 보여 줍니다.
 */
public abstract class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;
    private final Map<String, Object> details;

    protected BusinessException(ErrorCode errorCode) {
        this(errorCode, errorCode.defaultMessage(), Map.of(), null);
    }

    protected BusinessException(ErrorCode errorCode, String message) {
        this(errorCode, message, Map.of(), null);
    }

    protected BusinessException(ErrorCode errorCode, String message, Map<String, Object> details) {
        this(errorCode, message, details, null);
    }

    /** 다른 예외를 감쌀 때 (예: 하위 서비스 호출 실패 → DOWNSTREAM_FAILED) */
    protected BusinessException(
            ErrorCode errorCode, String message, Map<String, Object> details, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
        // Map.copyOf 는 null 값을 거부하므로 순서를 지키는 복사본을 둡니다.
        this.details =
                details == null
                        ? Map.of()
                        : Collections.unmodifiableMap(new LinkedHashMap<>(details));
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    /** 응답의 details. 없으면 빈 맵 */
    public Map<String, Object> getDetails() {
        return details;
    }
}
