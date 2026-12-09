package com.opstalk.agent.tools;

/**
 * LLM 에 등록할 도구 묶음 표시. 이 인터페이스를 구현한 빈의 {@code @Tool} 메서드가 모든 채팅 요청에 등록됩니다 ({@code
 * ChatOrchestrator}).
 *
 * <p>새 도구 클래스(22 의 {@code ProposalTools}, 24 의 {@code PolicyTools})도 {@code @Component} + {@code
 * implements AgentTools} 만 하면 됩니다.
 */
public interface AgentTools {}
