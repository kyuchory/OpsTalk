package com.opstalk.agent.chat;

import com.opstalk.agent.action.ActionCard;
import com.opstalk.agent.config.AgentProperties;
import com.opstalk.agent.conversation.ConversationService;
import com.opstalk.agent.conversation.Message;
import com.opstalk.agent.conversation.MessageRole;
import com.opstalk.agent.tools.AgentTools;
import com.opstalk.common.trace.TraceContext;
import com.opstalk.common.web.ErrorCode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Component;

/**
 * 채팅 한 바퀴 (docs/08 3장, 8장): 기록 로드 → LLM(OpenAI) 스트리밍 → SSE 전달 → 기록 저장.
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
 *
 * <p>ChatClient 를 쓰지 않고 {@link ChatModel} 을 직접 부릅니다. ChatClient 는 모델 응답을 다른 스레드로 넘겨 전달하는데, 도구는 그사이에
 * 실행돼 도구 알림을 바로 보냅니다. 그러면 도구 앞에서 한 말보다 도구 알림이 먼저 나가고 문단 나눔도 빠집니다. ChatModel 은 도구 앞에서 한 말을 같은 스레드에서
 * 먼저 넘긴 다음 도구를 실행하므로 순서가 지켜집니다.
 */
@Slf4j
@Component
public class ChatOrchestrator {

    /** OpenAI 가 콘텐츠 정책으로 답변을 막음 (finish_reason) */
    private static final String CONTENT_FILTER = "content_filter";

    private final ChatModel chatModel;
    private final SystemPromptProvider systemPrompt;
    private final ConversationService conversations;
    private final AgentProperties properties;

    /** {@link AgentTools} 를 구현한 빈의 {@code @Tool} 메서드. 모든 채팅 요청에 등록 */
    private final List<ToolCallback> tools;

    public ChatOrchestrator(
            ChatModel chatModel,
            SystemPromptProvider systemPrompt,
            ConversationService conversations,
            AgentProperties properties,
            List<AgentTools> tools) {
        this.chatModel = chatModel;
        this.systemPrompt = systemPrompt;
        this.conversations = conversations;
        this.properties = properties;
        this.tools =
                java.util.Arrays.stream(ToolCallbacks.from(tools.toArray()))
                        .<ToolCallback>map(LoggingToolCallback::new)
                        .toList();
    }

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

        List<org.springframework.ai.chat.messages.Message> messages = new ArrayList<>();
        messages.add(new SystemMessage(systemPrompt.get()));
        messages.addAll(toSpringAi(turn.history()));
        messages.add(new UserMessage(turn.question()));
        // 모델·온도 같은 나머지 옵션은 application.yml 의 기본 옵션과 합쳐짐
        ToolCallingChatOptions options =
                ToolCallingChatOptions.builder()
                        .toolCallbacks(tools)
                        .toolContext(toolContext(turn, recording))
                        .build();

        chatModel.stream(new Prompt(messages, options))
                .subscribe(
                        response -> {
                            for (Generation g : response.getResults()) {
                                String text = visibleText(g);
                                if (!text.isEmpty()) {
                                    // 도구 앞에서 한 말과 도구 뒤 답변이 붙지 않게 (도구 결과를 받은 다음 LLM 응답은 새 문단)
                                    if (recording.takeToolBreak() && !answer.isEmpty()) {
                                        text = "\n\n" + text;
                                    }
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
                boolean refused = CONTENT_FILTER.equalsIgnoreCase(finishReason);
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
                    "LLM 호출 실패 conversationId={} cause={}",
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

    /** 화면에 보낼 답변 글자. 도구 호출만 있는 조각은 글자가 없음 */
    static String visibleText(Generation generation) {
        AssistantMessage output = generation.getOutput();
        return output == null || output.getText() == null ? "" : output.getText();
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

    /**
     * 제안 도구가 내보낸 마지막 확인 카드 ID 를 기억 → 답변 메시지에 함께 저장 (docs/08 8장 최소 기준). 도구가 실행됐는지도 기억해 답변 문단을 나눕니다.
     */
    static final class ActionRecordingSink implements ChatStreamSink {

        private final ChatStreamSink delegate;
        private volatile UUID lastActionId;
        private final java.util.concurrent.atomic.AtomicBoolean toolRan =
                new java.util.concurrent.atomic.AtomicBoolean();

        ActionRecordingSink(ChatStreamSink delegate) {
            this.delegate = delegate;
        }

        UUID lastActionId() {
            return lastActionId;
        }

        /** 마지막 답변 글자 이후 도구가 실행됐는지. 읽으면 지움 */
        boolean takeToolBreak() {
            return toolRan.getAndSet(false);
        }

        @Override
        public void token(String text) {
            delegate.token(text);
        }

        @Override
        public void toolStart(String toolName, String label) {
            toolRan.set(true);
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
