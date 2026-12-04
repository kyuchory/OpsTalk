package com.opstalk.agent.chat;

import com.opstalk.agent.action.ActionCard;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.ai.chat.model.ToolContext;

/**
 * 채팅 스트리밍 없이 도구를 테스트하기 위한 sink (docs/13 7.3). 내보낸 내용을 리스트에 쌓아 둡니다.
 *
 * <pre>{@code
 * FakeChatStreamSink sink = new FakeChatStreamSink();
 * proposalTools.proposeRetry(List.of(1023L), sink.toolContext());
 * assertThat(sink.actions).hasSize(1);
 * }</pre>
 */
public class FakeChatStreamSink implements ChatStreamSink {

    public final List<String> tokens = new ArrayList<>();
    public final List<String> toolsStarted = new ArrayList<>();
    public final List<String> toolsEnded = new ArrayList<>();
    public final List<ActionCard> actions = new ArrayList<>();
    public final List<String> errors = new ArrayList<>();
    public Long doneMessageId;

    @Override
    public void token(String text) {
        tokens.add(text);
    }

    @Override
    public void toolStart(String toolName, String label) {
        toolsStarted.add(toolName);
    }

    @Override
    public void toolEnd(String toolName) {
        toolsEnded.add(toolName);
    }

    @Override
    public void action(ActionCard card) {
        actions.add(card);
    }

    @Override
    public void done(Long messageId) {
        doneMessageId = messageId;
    }

    @Override
    public void error(String code, String message) {
        errors.add(code);
    }

    /** 이 sink 를 담은 ToolContext (ChatOrchestrator 가 만드는 것과 같은 키) */
    public ToolContext toolContext() {
        return new ToolContext(
                Map.of(
                        ToolContextKeys.SINK,
                        this,
                        ToolContextKeys.CONVERSATION_ID,
                        UUID.fromString("00000000-0000-0000-0000-000000000001"),
                        ToolContextKeys.OPERATOR_ID,
                        1L,
                        ToolContextKeys.TRACE_ID,
                        "test-trace"));
    }
}
