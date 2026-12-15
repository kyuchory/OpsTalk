package com.opstalk.agent.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 후속 제안 설정 (docs/08 7.3).
 *
 * @param enabled 입고 완료 후 재처리 카드를 만들지
 * @param messageTimeout 안내 문장을 LLM 에 맡기는 최대 시간. 넘거나 실패하면 정해 둔 문장으로 대신함. 확인 응답이 이만큼 늦어질 수 있으므로 화면 요청
 *     시간 제한(15초)보다 충분히 짧게
 * @param policyTimeout 정책 검색(임베딩 API 재시도 포함)의 최대 시간. 넘으면 근거 없이 진행
 * @param policyQuery 재처리 순서 근거를 찾는 정책 검색 질문
 */
@ConfigurationProperties("agent.follow-up")
public record FollowUpProperties(
        boolean enabled, Duration messageTimeout, Duration policyTimeout, String policyQuery) {

    public FollowUpProperties {
        messageTimeout = messageTimeout == null ? Duration.ofSeconds(5) : messageTimeout;
        policyTimeout = policyTimeout == null ? Duration.ofSeconds(3) : policyTimeout;
        policyQuery =
                policyQuery == null || policyQuery.isBlank() ? "재고 부족 주문 재처리 우선순위" : policyQuery;
    }
}
