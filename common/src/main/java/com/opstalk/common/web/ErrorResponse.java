package com.opstalk.common.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;

/**
 * 모든 서비스의 에러 응답 본문 (docs/06 1.3).
 *
 * <pre>{@code
 * { "code": "INVALID_ORDER_STATE", "message": "...", "traceId": "a1b2c3", "details": { ... } }
 * }</pre>
 *
 * @param details 추가 정보. 없으면 JSON 에서 빠짐. VALIDATION_FAILED 는 {@code details.fields} 에 필드별 사유
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(
        String code, String message, String traceId, Map<String, Object> details) {

    public static ErrorResponse of(
            ErrorCode errorCode, String message, String traceId, Map<String, Object> details) {
        return new ErrorResponse(
                errorCode.name(),
                message,
                traceId,
                details == null || details.isEmpty() ? null : details);
    }

    public static ErrorResponse of(ErrorCode errorCode, String traceId) {
        return of(errorCode, errorCode.defaultMessage(), traceId, null);
    }
}
