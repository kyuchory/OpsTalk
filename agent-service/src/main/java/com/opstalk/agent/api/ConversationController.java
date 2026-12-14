package com.opstalk.agent.api;

import com.opstalk.agent.action.ActionCard;
import com.opstalk.agent.action.ActionService;
import com.opstalk.agent.chat.ChatOrchestrator;
import com.opstalk.agent.chat.ChatTurn;
import com.opstalk.agent.chat.SseChatStreamSink;
import com.opstalk.agent.config.AgentProperties;
import com.opstalk.agent.conversation.Conversation;
import com.opstalk.agent.conversation.ConversationService;
import com.opstalk.agent.conversation.Message;
import com.opstalk.common.web.OperatorContext;
import com.opstalk.common.web.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 대화 API (docs/06 6장). 모두 로그인한 운영자 본인의 대화만 다룹니다. */
@Validated
@RestController
@RequestMapping("/agent/conversations")
@RequiredArgsConstructor
public class ConversationController {

    private final ConversationService conversations;
    private final ChatOrchestrator orchestrator;
    private final AgentProperties properties;
    private final ActionService actions;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ConversationResponse start() {
        return ConversationResponse.from(conversations.start(OperatorContext.require()));
    }

    @GetMapping
    public PageResponse<ConversationResponse> list(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(PageResponse.MAX_SIZE) int size) {
        Page<Conversation> result = conversations.list(OperatorContext.require(), page, size);
        return PageResponse.of(
                result.getContent(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                ConversationResponse::from);
    }

    /** 새로고침 시 화면 복원. 답변에 확인 카드가 있으면 카드의 최신 상태를 붙임 */
    @GetMapping("/{id}/messages")
    public List<ChatMessageResponse> messages(@PathVariable UUID id) {
        List<Message> history = conversations.history(id, OperatorContext.require());
        Map<UUID, ActionCard> cards =
                actions.cards(
                        history.stream()
                                .map(Message::getActionId)
                                .filter(Objects::nonNull)
                                .toList());
        return history.stream()
                .map(
                        m ->
                                ChatMessageResponse.from(
                                        m,
                                        m.getActionId() == null
                                                ? null
                                                : cards.get(m.getActionId())))
                .toList();
    }

    /**
     * 질문 보내기. 응답은 SSE (token → … → done, 실패 시 error).
     *
     * <p>대화 없음(404)·중복 메시지(409)·입력 오류(400)는 스트림을 열기 전이라 일반 JSON 에러로 응답합니다.
     */
    @PostMapping("/{id}/messages")
    public SseEmitter send(@PathVariable UUID id, @Valid @RequestBody SendMessageRequest request) {
        ChatTurn turn =
                orchestrator.begin(
                        id, OperatorContext.require(), request.text(), request.clientMessageId());
        SseEmitter emitter = new SseEmitter(properties.chatTimeout().toMillis());
        orchestrator.stream(turn, new SseChatStreamSink(emitter));
        return emitter;
    }
}
