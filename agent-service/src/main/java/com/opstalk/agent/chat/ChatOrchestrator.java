package com.opstalk.agent.chat;

import com.opstalk.agent.action.ActionCard;
import com.opstalk.agent.config.AgentProperties;
import com.opstalk.agent.conversation.ConversationService;
import com.opstalk.agent.conversation.Message;
import com.opstalk.agent.conversation.MessageRole;
import com.opstalk.common.trace.TraceContext;
import com.opstalk.common.web.ErrorCode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.Generation;
import org.springframework.stereotype.Component;

/**
 * 채팅 한 바퀴 (docs/08 3장, 8장): 기록 로드 → Claude 스트리밍 → SSE 전달 → 기록 저장.
 *
 * <p>두 단계로 나눕니다.
 *
 * <ol>
 *   <li>{@link #begin}: 요청 스레드에서 대화 확인·질문 저장. 여기서 난 오류(404, 409)는 일반 JSON 에러 응답
 *   <li>{@link #stream}: 답변 스트리밍. 여기서 난 오류는 SSE {@code error} 이벤트
 * </ol>
 *
 * <p>도구 호출 반복은 Spring AI 가 내부에서 처리합니다. 도구는 {@link ToolContextKeys} 로 sink·대화·운영자·traceId 를 꺼냅니다. 도구
 * 등록은 21(조회), 22(제안)에서 합니다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatOrchestrator {

    /** Claude 가 안전상 답변을 거절함 (stop_reason) */
    private static final String REFUSAL = "refusal";

    private final ChatClient chatClient;
    private final SystemPromptProvider systemPrompt;
    private final ConversationService conversations;
    private final AgentProperties properties;

    /** 대화 확인, 최근 기록 로드, 질문 저장. 남의 대화면 404, 같은 clientMessageId 면 409 */
    public ChatTurn begin(
            UUID conversationId, long operatorId, String text, String clientMessageId) {
        conversations.requireOwned(conversationId, operatorId);
        List<Message> history = conversations.recent(conversationId, properties.historyLimit());
        Message question = conversations.saveQuestion(conversationId, text, clientMessageId);
        return new ChatTurn(
                conversationId,
                operatorId,
                TraceContext.currentTraceId(),
                text,
                question.getId(),
                history);
    }

    /** 답변을 스트리밍합니다. 바로 돌아오고, 이후 이벤트는 sink 로 나갑니다. */
    public void stream(ChatTurn turn, ChatStreamSink sink) {
        ActionRecordingSink recording = new ActionRecordingSink(sink);
        StringBuilder answer = new StringBuilder();
        AtomicReference<String> finishReason = new AtomicReference<>();

        chatClient
                .prompt()
                .system(systemPrompt.get())
                .messages(toSpringAi(turn.history()))
                .user(turn.question())
                .toolContext(toolContext(turn, recording))
                .stream()
                .chatResponse()
                .subscribe(
                        response -> {
                            for (Generation g : response.getResults()) {
                                String text = visibleText(g);
                                if (!text.isEmpty()) {
                                    answer.append(text);
                                    recording.token(text);
                                }
                                String reason = g.getMetadata().getFinishReason();
                                if (reason != null) {
                                    finishReason.set(reason);
                                }
                            }
                        },
                        error -> fail(turn, recording, error),
                        () -> complete(turn, recording, answer.toString(), finishReason.get()));
    }

    private void complete(
            ChatTurn turn, ActionRecordingSink sink, String answer, String finishReason) {
        try (var ignored = TraceContext.open(turn.traceId())) {
            if (answer.isBlank()) {
                boolean refused = REFUSAL.equalsIgnoreCase(finishReason);
                log.warn(
                        "빈 답변 conversationId={} finishReason={}",
                        turn.conversationId(),
                        finishReason);
                conversations.discardQuestion(turn.questionMessageId());
                sink.error(
                        ErrorCode.LLM_UNAVAILABLE.name(),
                        refused
                                ? "이 질문에는 답할 수 없습니다. 질문을 바꿔 다시 시도해 주세요."
                                : ErrorCode.LLM_UNAVAILABLE.defaultMessage());
                return;
            }
            long messageId =
                    conversations.saveAnswer(
                            turn.conversationId(), turn.question(), answer, sink.lastActionId());
            log.info(
                    "채팅 답변 conversationId={} messageId={} length={} finishReason={}",
                    turn.conversationId(),
                    messageId,
                    answer.length(),
                    finishReason);
            sink.done(messageId);
        } catch (RuntimeException e) {
            log.error("채팅 답변 저장 실패 conversationId={}", turn.conversationId(), e);
            sink.error(ErrorCode.INTERNAL_ERROR.name(), ErrorCode.INTERNAL_ERROR.defaultMessage());
        }
    }

    private void fail(ChatTurn turn, ChatStreamSink sink, Throwable error) {
        try (var ignored = TraceContext.open(turn.traceId())) {
            // API 키·프롬프트 전문은 남기지 않음 (docs/14). 예외 메시지에는 HTTP 상태와 API 의 오류 설명만 있음
            log.error(
                    "Claude 호출 실패 conversationId={} cause={}",
                    turn.conversationId(),
                    error.toString());
            try {
                conversations.discardQuestion(turn.questionMessageId());
            } catch (RuntimeException e) {
                log.error("실패한 질문 삭제 실패 messageId={}", turn.questionMessageId(), e);
            }
            sink.error(
                    ErrorCode.LLM_UNAVAILABLE.name(), ErrorCode.LLM_UNAVAILABLE.defaultMessage());
        }
    }

    /**
     * 화면에 보낼 답변 글자. thinking 블록(생각 과정, 서명)은 답변이 아니므로 뺍니다.
     *
     * <p>Spring AI 1.0 은 thinking 블록도 Generation 으로 내보내고, metadata 에 {@code signature}·{@code
     * thinking} 을 답니다.
     */
    static String visibleText(Generation generation) {
        AssistantMessage output = generation.getOutput();
        if (output == null || output.getText() == null) {
            return "";
        }
        Map<String, Object> metadata = output.getMetadata();
        if (metadata.containsKey("signature") || Boolean.TRUE.equals(metadata.get("thinking"))) {
            return "";
        }
        return output.getText();
    }

    private static List<org.springframework.ai.chat.messages.Message> toSpringAi(
            List<Message> history) {
        return history.stream()
                .map(
                        m ->
                                m.getRole() == MessageRole.USER
                                        ? (org.springframework.ai.chat.messages.Message)
                                                new UserMessage(m.text())
                                        : new AssistantMessage(m.text()))
                .toList();
    }

    private static Map<String, Object> toolContext(ChatTurn turn, ChatStreamSink sink) {
        Map<String, Object> context = new HashMap<>();
        context.put(ToolContextKeys.SINK, sink);
        context.put(ToolContextKeys.CONVERSATION_ID, turn.conversationId());
        context.put(ToolContextKeys.OPERATOR_ID, turn.operatorId());
        if (turn.traceId() != null) {
            context.put(ToolContextKeys.TRACE_ID, turn.traceId());
        }
        return context;
    }

    /** 제안 도구가 내보낸 마지막 확인 카드 ID 를 기억 → 답변 메시지에 함께 저장 (docs/08 8장 최소 기준) */
    static final class ActionRecordingSink implements ChatStreamSink {

        private final ChatStreamSink delegate;
        private volatile UUID lastActionId;

        ActionRecordingSink(ChatStreamSink delegate) {
            this.delegate = delegate;
        }

        UUID lastActionId() {
            return lastActionId;
        }

        @Override
        public void token(String text) {
            delegate.token(text);
        }

        @Override
        public void toolStart(String toolName, String label) {
            delegate.toolStart(toolName, label);
        }

        @Override
        public void toolEnd(String toolName) {
            delegate.toolEnd(toolName);
        }

        @Override
        public void action(ActionCard card) {
            lastActionId = card.actionId();
            delegate.action(card);
        }

        @Override
        public void done(Long messageId) {
            delegate.done(messageId);
        }

        @Override
        public void error(String code, String message) {
            delegate.error(code, message);
        }
    }
}
