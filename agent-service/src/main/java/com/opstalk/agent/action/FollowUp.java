package com.opstalk.agent.action;

/**
 * 확인 응답에 붙는 후속 제안 (docs/08 7.3, docs/06 6장 confirm 응답의 {@code followUp}). 입고가 끝나 보류 주문을 처리할 수 있을 때
 * 재처리 카드를 함께 돌려줍니다. 화면은 message 와 action 을 채팅에 이어 붙입니다.
 *
 * <p>확인 요청에는 대화 SSE 가 열려 있지 않으므로 알림 SSE 가 아니라 이 응답으로 돌려줍니다.
 *
 * @param message 채팅에 붙일 AI 안내 문장
 * @param action 재처리 확인 카드 (PROPOSED)
 */
public record FollowUp(String message, ActionCard action) {}
