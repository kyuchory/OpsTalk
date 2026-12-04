package com.opstalk.common.event;

/** Kafka 레코드 헤더 이름 (docs/04 2장). 본문을 파싱하지 않고 필터링·로그를 하기 위해 봉투 값을 헤더에도 넣습니다. */
public final class EventHeaders {

    public static final String EVENT_TYPE = "eventType";
    public static final String TRACE_ID = "traceId";

    private EventHeaders() {}
}
