package com.opstalk.common.event;

/** 이벤트 JSON 이 계약(docs/04)과 맞지 않아 읽거나 쓸 수 없을 때 */
public class EventFormatException extends RuntimeException {

    public EventFormatException(String message, Throwable cause) {
        super(message, cause);
    }
}
