package com.opstalk.agent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 정책 문서 RAG 설정 (docs/08 9장).
 *
 * @param seed 기동 시 정책 문서가 하나도 없으면 {@code classpath:policies/*.md} 를 적재
 * @param topK 검색 결과 최대 조각 수
 * @param similarityThreshold 이보다 덜 비슷한 조각은 버림 (0~1, 코사인 유사도). 근거가 없으면 없다고 답하게 하는 장치
 */
@ConfigurationProperties("agent.policy")
public record PolicyProperties(Boolean seed, Integer topK, Double similarityThreshold) {

    public PolicyProperties {
        seed = seed == null || seed;
        topK = topK == null || topK <= 0 ? 4 : topK;
        similarityThreshold = similarityThreshold == null ? 0.35 : similarityThreshold;
    }
}
