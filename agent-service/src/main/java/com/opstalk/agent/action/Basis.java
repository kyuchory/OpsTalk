package com.opstalk.agent.action;

/**
 * 제안 근거 (RAG 검색 결과의 출처).
 *
 * @param source 정책 문서 제목 (예: "재고 부족 처리 기준")
 * @param section 문서 안 위치 (예: "3. 재처리 우선순위")
 */
public record Basis(String source, String section) {}
