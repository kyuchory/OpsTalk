package com.opstalk.common.web;

import com.opstalk.common.trace.TraceContext;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 컨트롤러 밖(필터, 서블릿 컨테이너)에서 난 오류도 같은 {@link ErrorResponse} 로 응답합니다.
 *
 * <p>Spring Boot 기본 {@code BasicErrorController} 의 {@code {"timestamp", "status", "error", "path"}}
 * 응답을 대신합니다. 컨트롤러 안의 예외는 {@link GlobalExceptionHandler} 가 먼저 처리하므로 여기까지 오지 않습니다.
 */
@RestController
@RequestMapping("${server.error.path:${error.path:/error}}")
public class ErrorResponseController implements ErrorController {

    @RequestMapping
    public ResponseEntity<ErrorResponse> error(HttpServletRequest request) {
        Object attr = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int status = attr instanceof Integer s ? s : 500;
        ErrorCode code = ErrorCodes.fromHttpStatus(status);
        return ResponseEntity.status(status)
                .contentType(
                        MediaType.APPLICATION_JSON) // Accept 가 text/event-stream 이어도 JSON 에러 (406
                // 방지)
                .body(
                        ErrorResponse.of(
                                code, code.defaultMessage(), TraceContext.currentTraceId(), null));
    }
}
