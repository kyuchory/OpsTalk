package com.opstalk.common.event;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * 이벤트 JSON 규칙 (docs/04 2장, 호환성 규칙 1).
 *
 * <ul>
 *   <li>시간: ISO-8601 문자열 (숫자 타임스탬프 아님)
 *   <li>모르는 필드는 무시: 발행 측이 필드를 추가해도 수신 측이 깨지지 않음
 * </ul>
 *
 * <p>Spring 애플리케이션에서는 Spring Boot 의 ObjectMapper 가 같은 규칙을 따르므로 그것을 씁니다. 이 클래스는 Spring 밖(단위 테스트,
 * testFixtures)에서 같은 규칙의 ObjectMapper 가 필요할 때 씁니다.
 */
public final class EventJson {

    private EventJson() {}

    public static ObjectMapper newObjectMapper() {
        return configure(new ObjectMapper());
    }

    public static ObjectMapper configure(ObjectMapper objectMapper) {
        return objectMapper
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }
}
