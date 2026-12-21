package com.opstalk.common.web;

/**
 * 에러 코드 (docs/06 1.3 표와 1:1). 새 코드가 필요하면 06 문서부터 고칩니다.
 *
 * <p>HTTP 상태는 숫자로 둡니다. common 이 Spring Web 에 의존하지 않게 하기 위해서입니다.
 */
public enum ErrorCode {
    VALIDATION_FAILED(400, "요청 값이 올바르지 않습니다."),
    IDEMPOTENCY_KEY_REQUIRED(400, "Idempotency-Key 헤더가 필요합니다."),
    UNAUTHENTICATED(401, "로그인이 필요합니다."),
    LOGIN_FAILED(401, "아이디 또는 비밀번호가 올바르지 않습니다."),
    FORBIDDEN(403, "접근 권한이 없습니다."),
    ORDER_NOT_FOUND(404, "주문을 찾을 수 없습니다."),
    CUSTOMER_NOT_FOUND(404, "거래처를 찾을 수 없습니다."),
    PRODUCT_NOT_FOUND(404, "품목을 찾을 수 없습니다."),
    ACTION_NOT_FOUND(404, "확인 작업을 찾을 수 없습니다."),
    CONVERSATION_NOT_FOUND(404, "대화를 찾을 수 없습니다."),
    NOT_FOUND(404, "요청한 주소를 찾을 수 없습니다."),
    METHOD_NOT_ALLOWED(405, "지원하지 않는 요청 방식입니다."),
    INVALID_ORDER_STATE(409, "현재 주문 상태에서는 할 수 없는 작업입니다."),
    ORDER_BUSY(409, "다른 작업이 이 주문을 처리하고 있습니다. 잠시 후 다시 시도해 주세요."),
    ACTION_ALREADY_HANDLED(409, "이미 처리된 확인 작업입니다."),
    ACTION_EXPIRED(409, "확인 시간이 지났습니다."),
    IDEMPOTENCY_IN_PROGRESS(409, "같은 요청을 아직 처리하고 있습니다."),
    IDEMPOTENCY_KEY_REUSED(422, "같은 Idempotency-Key 로 다른 요청을 보냈습니다."),
    DOWNSTREAM_FAILED(502, "연결된 서비스에서 오류가 발생했습니다."),
    LLM_UNAVAILABLE(503, "AI 응답을 받을 수 없습니다. 잠시 후 다시 시도해 주세요."),
    INTERNAL_ERROR(500, "서버 오류가 발생했습니다.");

    private final int httpStatus;
    private final String defaultMessage;

    ErrorCode(int httpStatus, String defaultMessage) {
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public int httpStatus() {
        return httpStatus;
    }

    /** 상황별 메시지가 없을 때 쓰는 기본 문구. 운영자에게 그대로 보여 줄 수 있는 한국어 문장 */
    public String defaultMessage() {
        return defaultMessage;
    }
}
