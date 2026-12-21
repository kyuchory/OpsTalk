package com.opstalk.common.trace;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class TraceContextTest {

    @AfterEach
    void clear() {
        MDC.clear();
    }

    @Test
    void 연_범위_안에서만_traceId가_보인다() {
        try (var ignored = TraceContext.open("abc123")) {
            assertThat(TraceContext.currentTraceId()).isEqualTo("abc123");
            assertThat(MDC.get("traceId")).isEqualTo("abc123");
        }
        assertThat(TraceContext.currentTraceId()).isNull();
    }

    @Test
    void 중첩해서_열면_닫을_때_바깥_값으로_돌아간다() {
        try (var outer = TraceContext.open("outer")) {
            try (var inner = TraceContext.open("inner")) {
                assertThat(TraceContext.currentTraceId()).isEqualTo("inner");
            }
            assertThat(TraceContext.currentTraceId()).isEqualTo("outer");
        }
    }

    @Test
    void 값이_없으면_새로_만든다() {
        try (var ignored = TraceContext.open(null)) {
            assertThat(TraceContext.currentTraceId()).matches("[0-9a-f]{16}");
        }
    }

    @Test
    void 형식이_맞지_않는_값은_이어_쓰지_않는다() {
        // 줄바꿈으로 로그 줄을 위조하거나, 너무 긴 값을 넣는 경우
        try (var ignored = TraceContext.open("abc\nERROR 가짜 로그")) {
            assertThat(TraceContext.currentTraceId()).matches("[0-9a-f]{16}");
        }
        try (var ignored = TraceContext.open("a".repeat(65))) {
            assertThat(TraceContext.currentTraceId()).matches("[0-9a-f]{16}");
        }
    }
}
