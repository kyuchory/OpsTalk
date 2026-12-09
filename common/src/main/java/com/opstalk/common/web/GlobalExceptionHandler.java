package com.opstalk.common.web;

import com.opstalk.common.trace.TraceContext;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * 모든 예외를 {@link ErrorResponse} 로 바꿉니다 (docs/06 1.3). 컨트롤러에는 try-catch 를 두지 않습니다 (docs/14 3.1).
 *
 * <p>서비스가 자기 {@code @RestControllerAdvice} 를 만들면 그쪽이 먼저 적용됩니다 (이 클래스는 가장 낮은 우선순위).
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorResponse> handleBusiness(BusinessException e) {
        ErrorCode code = e.getErrorCode();
        if (code.httpStatus() >= 500) {
            log.error("업무 예외 code={} message={}", code, e.getMessage(), e);
        } else {
            log.warn("업무 예외 code={} message={}", code, e.getMessage());
        }
        return respond(code, e.getMessage(), e.getDetails());
    }

    /** {@code @Valid @RequestBody} 검증 실패 → details.fields 에 필드별 사유 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleBodyValidation(MethodArgumentNotValidException e) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (FieldError error : e.getBindingResult().getFieldErrors()) {
            fields.putIfAbsent(error.getField(), error.getDefaultMessage());
        }
        log.warn("요청 값 오류 fields={}", fields);
        return respond(
                ErrorCode.VALIDATION_FAILED,
                ErrorCode.VALIDATION_FAILED.defaultMessage(),
                Map.of("fields", fields));
    }

    /** {@code @RequestParam @Positive} 같은 메서드 파라미터 검증 실패 */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ErrorResponse> handleParamValidation(HandlerMethodValidationException e) {
        Map<String, String> fields = new LinkedHashMap<>();
        e.getParameterValidationResults()
                .forEach(
                        result -> {
                            String name = result.getMethodParameter().getParameterName();
                            result.getResolvableErrors().stream()
                                    .findFirst()
                                    .ifPresent(err -> fields.put(name, err.getDefaultMessage()));
                        });
        log.warn("요청 값 오류 fields={}", fields);
        return respond(
                ErrorCode.VALIDATION_FAILED,
                ErrorCode.VALIDATION_FAILED.defaultMessage(),
                Map.of("fields", fields));
    }

    /** 필수 헤더 없음. Idempotency-Key 는 전용 코드 (docs/06 1.3) */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ErrorResponse> handleMissingHeader(MissingRequestHeaderException e) {
        log.warn("필수 헤더 없음 header={}", e.getHeaderName());
        if (IDEMPOTENCY_KEY_HEADER.equalsIgnoreCase(e.getHeaderName())) {
            return respond(
                    ErrorCode.IDEMPOTENCY_KEY_REQUIRED,
                    ErrorCode.IDEMPOTENCY_KEY_REQUIRED.defaultMessage(),
                    null);
        }
        return respond(
                ErrorCode.VALIDATION_FAILED,
                "%s 헤더가 필요합니다.".formatted(e.getHeaderName()),
                Map.of("header", e.getHeaderName()));
    }

    /** 경로·쿼리 값의 타입이 다름 (예: /orders/abc) */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        log.warn("요청 값 타입 오류 name={} value={}", e.getName(), e.getValue());
        return respond(
                ErrorCode.VALIDATION_FAILED,
                "%s 값이 올바르지 않습니다.".formatted(e.getName()),
                Map.of("fields", Map.of(e.getName(), "형식이 올바르지 않습니다.")));
    }

    /** 본문 JSON 을 읽을 수 없음 (문법 오류, enum 에 없는 값 등) */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleUnreadable(HttpMessageNotReadableException e) {
        log.warn("요청 본문 해석 실패 reason={}", e.getMostSpecificCause().getMessage());
        return respond(ErrorCode.VALIDATION_FAILED, "요청 본문을 읽을 수 없습니다.", null);
    }

    /**
     * 비동기 응답(SSE 알림·채팅 스트림)의 시간 초과. 연결을 정한 시간만큼 열어 두었다 닫는 <b>정상 종료</b>라 오류로 남기지 않습니다. 브라우저는 다시
     * 연결합니다.
     *
     * <p>이미 {@code text/event-stream} 으로 응답이 시작돼 JSON 을 쓸 수 없으므로 본문 없이 끝냅니다(null = 처리 완료).
     */
    @ExceptionHandler(AsyncRequestTimeoutException.class)
    public ResponseEntity<Void> handleAsyncTimeout(AsyncRequestTimeoutException e) {
        log.debug("비동기 응답 시간 초과 (SSE 정상 종료)");
        return null;
    }

    /** 나머지 전부. Spring MVC 가 상태 코드를 정해 둔 예외(없는 경로 404, 메서드 405 등)는 그 상태를 따르고, 그 외는 500. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleOther(Exception e) {
        if (e instanceof org.springframework.web.ErrorResponse spring) {
            int status = spring.getStatusCode().value();
            ErrorCode code = ErrorCodes.fromHttpStatus(status);
            if (status >= 500) {
                log.error("요청 처리 실패 status={}", status, e);
            } else {
                log.warn("요청 오류 status={} reason={}", status, e.getMessage());
            }
            return ResponseEntity.status(status)
                    .contentType(
                            MediaType.APPLICATION_JSON) // Accept 가 text/event-stream 이어도 JSON 에러
                    // (406 방지)
                    .body(
                            ErrorResponse.of(
                                    code,
                                    code.defaultMessage(),
                                    TraceContext.currentTraceId(),
                                    null));
        }
        log.error("처리하지 못한 예외", e);
        return respond(ErrorCode.INTERNAL_ERROR, ErrorCode.INTERNAL_ERROR.defaultMessage(), null);
    }

    private static ResponseEntity<ErrorResponse> respond(
            ErrorCode code, String message, Map<String, Object> details) {
        return ResponseEntity.status(code.httpStatus())
                .contentType(
                        MediaType.APPLICATION_JSON) // Accept 가 text/event-stream 이어도 JSON 에러 (406
                // 방지)
                .body(ErrorResponse.of(code, message, TraceContext.currentTraceId(), details));
    }
}
