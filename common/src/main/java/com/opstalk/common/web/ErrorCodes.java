package com.opstalk.common.web;

/** 업무 예외가 아닌 오류(프레임워크·서블릿 컨테이너·Gateway)의 HTTP 상태 → {@link ErrorCode}. */
public final class ErrorCodes {

    private ErrorCodes() {}

    public static ErrorCode fromHttpStatus(int status) {
        return switch (status) {
            case 400 -> ErrorCode.VALIDATION_FAILED;
            case 401 -> ErrorCode.UNAUTHENTICATED;
            case 403 -> ErrorCode.FORBIDDEN;
            case 404 -> ErrorCode.NOT_FOUND;
            case 405 -> ErrorCode.METHOD_NOT_ALLOWED;
            default ->
                    status >= 400 && status < 500
                            ? ErrorCode.VALIDATION_FAILED
                            : ErrorCode.INTERNAL_ERROR;
        };
    }
}
