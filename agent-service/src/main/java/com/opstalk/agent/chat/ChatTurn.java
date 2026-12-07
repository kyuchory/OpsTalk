package com.opstalk.agent.chat;

import com.opstalk.agent.conversation.Message;
import java.util.List;
import java.util.UUID;

/**
 * 질문 한 번의 처리 단위. {@link ChatOrchestrator#begin} 이 검증·저장을 마치고 만듭니다.
 *
 * @param history 이번 질문 전까지의 최근 기록 (오래된 순)
 * @param questionMessageId 저장된 질문 메시지. 답변에 실패하면 지움
 */
public record ChatTurn(
        UUID conversationId,
        long operatorId,
        String traceId,
        String question,
        long questionMessageId,
        List<Message> history) {}
