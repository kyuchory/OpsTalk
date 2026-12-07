package com.opstalk.agent.tools;

import com.opstalk.agent.chat.ChatStreamSink;
import com.opstalk.agent.chat.ToolContextKeys;
import com.opstalk.common.trace.TraceContext;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.dao.DataAccessException;
import org.springframework.web.client.RestClientException;

/**
 * 조회 도구 공통 처리.
 *
 * <ul>
 *   <li>화면에 진행 표시: SSE {@code tool} start → end (docs/06 6장)
 *   <li>traceId: 도구는 Spring AI 가 다른 스레드에서 부르므로 대화의 traceId 를 다시 열어 로그·서비스 호출에 이어 줌
 *   <li>서비스·DB·임베딩 실패는 예외 대신 {@link ToolResults.Failure} 로 돌려줌
 * </ul>
 */
@Slf4j
final class ToolCalls {

    private ToolCalls() {}

    static Object run(ToolContext ctx, String name, String label, Supplier<Object> body) {
        ChatStreamSink sink = ChatStreamSink.from(ctx);
        Object traceId = ctx.getContext().get(ToolContextKeys.TRACE_ID);
        try (var ignored = TraceContext.open(traceId == null ? null : traceId.toString())) {
            sink.toolStart(name, label);
            try {
                return body.get();
            } catch (RestClientException e) {
                log.warn("도구 실패 tool={} cause={}", name, e.toString());
                return new ToolResults.Failure("주문·재고 서비스에서 조회하지 못했습니다. 잠시 후 다시 시도해야 합니다.");
            } catch (DataAccessException e) {
                log.warn("도구 실패 tool={} cause={}", name, e.toString());
                return new ToolResults.Failure("현황 데이터를 조회하지 못했습니다.");
            } catch (RuntimeException e) {
                // 임베딩(OpenAI) 오류 등. 대화는 이어 가고 원인은 로그로
                log.error("도구 실패 tool={}", name, e);
                return new ToolResults.Failure("조회 중 오류가 났습니다.");
            } finally {
                sink.toolEnd(name);
            }
        }
    }

    static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
