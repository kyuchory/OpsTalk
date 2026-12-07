package com.opstalk.common.trace;

import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;

/**
 * 현재 스레드의 traceId (로그 MDC 키 {@value #MDC_KEY}).
 *
 * <p>HTTP 요청은 {@code TraceIdFilter} 가 자동으로 엽니다. Kafka 리스너는 이벤트의 traceId 로 직접 엽니다 (docs/04 8장).
 *
 * <pre>{@code
 * try (var ignored = TraceContext.open(envelope.traceId())) {
 *     reservationService.reserve(envelope);   // 이 안의 로그·발행 이벤트에 같은 traceId
 * }
 * }</pre>
 *
 * 이벤트를 만들 때는 {@link #currentTraceId()} 로 꺼내 봉투에 담습니다 (docs/07 OutboxAppender).
 */
public final class TraceContext {

    public static final String HEADER = "X-Trace-Id";
    public static final String MDC_KEY = "traceId";

    /** 밖에서 온 값은 이 형식일 때만 이어 씀. 로그 위조·과도한 길이 방지 */
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private TraceContext() {}

    /**
     * traceId 를 열고, 닫을 때 이전 값으로 되돌립니다.
     *
     * @param traceId 이어받을 값. 비었거나 형식이 맞지 않으면 새로 만듭니다.
     */
    public static Scope open(String traceId) {
        String previous = MDC.get(MDC_KEY);
        MDC.put(MDC_KEY, isValid(traceId) ? traceId : newTraceId());
        return () -> {
            if (previous == null) {
                MDC.remove(MDC_KEY);
            } else {
                MDC.put(MDC_KEY, previous);
            }
        };
    }

    /** 현재 traceId. 열린 범위 밖이면 null */
    public static String currentTraceId() {
        return MDC.get(MDC_KEY);
    }

    /** 16자리 16진수 (예: 3f9a0c1d2e4b5a6f) */
    public static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    /** 밖에서 받은 traceId 를 그대로 이어 써도 되는지 (Gateway 도 같은 규칙) */
    public static boolean isValid(String traceId) {
        return traceId != null && VALID.matcher(traceId).matches();
    }

    /** try-with-resources 용. close 가 예외를 던지지 않습니다. */
    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }
}
