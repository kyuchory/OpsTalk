package com.opstalk.agent.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 에이전트 설정 (docs/08 4장).
 *
 * @param historyLimit LLM 에 다시 보내는 최근 메시지 수 (질문·답변 합계)
 * @param chatTimeout 답변 스트림 최대 시간. 넘으면 화면 연결만 닫고, 답변은 끝까지 받아 저장
 */
@ConfigurationProperties("agent")
public record AgentProperties(int historyLimit, Duration chatTimeout) {

    public AgentProperties {
        historyLimit = historyLimit <= 0 ? 20 : historyLimit;
        chatTimeout = chatTimeout == null ? Duration.ofMinutes(2) : chatTimeout;
    }
}
