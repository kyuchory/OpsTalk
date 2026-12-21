package com.opstalk.agent.chat;

import com.opstalk.agent.action.ActionCard;
import org.springframework.ai.chat.model.ToolContext;

/**
 * 한 채팅 요청의 SSE 출력 (docs/08 11장 경계 계약, docs/06 6장 이벤트 표).
 *
 * <p>구현: 사람 2 (채팅, SseEmitter) / 사용: 사람 1 의 제안 도구가 {@link #action} 으로 확인 카드를 내보냄. 테스트에서는 {@code
 * FakeChatStreamSink} 를 씁니다.
 */
public interface ChatStreamSink {

    /** SSE {@code token}: 답변 토큰 */
    void token(String text);

    /** SSE {@code tool} phase=start: 도구 진행 표시 (예: "재고 조회 중") */
    void toolStart(String toolName, String label);

    /** SSE {@code tool} phase=end */
    void toolEnd(String toolName);

    /** SSE {@code action}: 확인 카드 */
    void action(ActionCard card);

    /** SSE {@code done}: 응답 끝. 저장된 assistant 메시지 ID */
    void done(Long messageId);

    /** SSE {@code error}: code 는 ErrorCode 이름 (예: LLM_UNAVAILABLE) */
    void error(String code, String message);

    /** 도구 안에서 현재 요청의 sink 를 꺼냅니다. ChatOrchestrator 가 {@link ToolContextKeys#SINK} 로 넣어 둡니다. */
    static ChatStreamSink from(ToolContext toolContext) {
        Object sink = toolContext.getContext().get(ToolContextKeys.SINK);
        if (sink instanceof ChatStreamSink chatStreamSink) {
            return chatStreamSink;
        }
        throw new IllegalStateException(
                "ToolContext 에 ChatStreamSink 가 없습니다. ChatOrchestrator 설정을 확인하세요.");
    }
}
