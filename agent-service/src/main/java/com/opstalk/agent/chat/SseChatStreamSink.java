package com.opstalk.agent.chat;

import com.opstalk.agent.action.ActionCard;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * {@link ChatStreamSink} 의 SSE 구현 (docs/06 6장 이벤트 표).
 *
 * <ul>
 *   <li>토큰·도구 이벤트는 서로 다른 스레드에서 올 수 있어 보내기를 직렬화합니다.
 *   <li>화면이 연결을 끊어도 예외를 밖으로 던지지 않습니다. 답변 생성·저장은 계속되고, 새로고침하면 기록에서 보입니다.
 *   <li>{@code done}·{@code error} 를 보내면 스트림을 닫습니다.
 * </ul>
 */
@Slf4j
public class SseChatStreamSink implements ChatStreamSink {

    private final SseEmitter emitter;
    private boolean closed;

    public SseChatStreamSink(SseEmitter emitter) {
        this.emitter = emitter;
        emitter.onCompletion(this::markClosed);
        emitter.onTimeout(this::markClosed);
        emitter.onError(e -> markClosed());
    }

    @Override
    public void token(String text) {
        send("token", Map.of("text", text));
    }

    @Override
    public void toolStart(String toolName, String label) {
        send("tool", Map.of("name", toolName, "phase", "start", "label", label));
    }

    @Override
    public void toolEnd(String toolName) {
        send("tool", Map.of("name", toolName, "phase", "end"));
    }

    @Override
    public void action(ActionCard card) {
        send("action", card);
    }

    @Override
    public void done(Long messageId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("messageId", messageId);
        send("done", data);
        complete();
    }

    @Override
    public void error(String code, String message) {
        send("error", Map.of("code", code, "message", message));
        complete();
    }

    private synchronized void send(String event, Object data) {
        if (closed) {
            return;
        }
        try {
            emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            // 화면이 연결을 끊음. 이후 이벤트는 버림
            log.info("채팅 스트림 연결 끊김 event={} cause={}", event, e.toString());
            closed = true;
        }
    }

    private synchronized void complete() {
        if (!closed) {
            closed = true;
            emitter.complete();
        }
    }

    private synchronized void markClosed() {
        closed = true;
    }
}
