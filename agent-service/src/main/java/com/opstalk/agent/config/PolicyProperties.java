package com.opstalk.agent.config;

import com.opstalk.agent.rag.PolicySearch;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 정책 문서 RAG 설정 (docs/08 9장).
 *
 * @param seed 기동 시 정책 문서가 하나도 없으면 {@code classpath:policies/*.md} 를 적재
 * @param topK 검색 결과 최대 조각 수
 * @param similarityThreshold 이보다 덜 비슷한 조각은 버림 (0~1, 코사인 유사도). 근거가 없으면 없다고 답하게 하는 장치
 * @param searchMode 검색 방식 (VECTOR, HYBRID, HYBRID_RERANK). docs/ai-eval.md 의 비교로 기본값을 정함
 * @param keywordMinCoverage 하이브리드: 임베딩 기준에 못 미쳐도 질문 낱말을 이 비율 이상 담은 조각은 남김 (0~1)
 * @param rerankCandidates 재순위: LLM 에 보여 줄 하이브리드 상위 후보 수
 * @param rerankTimeout 재순위 LLM 호출 최대 시간 (재시도 포함). 넘으면 하이브리드 결과로
 */
@ConfigurationProperties("agent.policy")
public record PolicyProperties(
        Boolean seed,
        Integer topK,
        Double similarityThreshold,
        PolicySearch.Mode searchMode,
        Double keywordMinCoverage,
        Integer rerankCandidates,
        Duration rerankTimeout) {

    public PolicyProperties {
        seed = seed == null || seed;
        topK = topK == null || topK <= 0 ? 4 : topK;
        similarityThreshold = similarityThreshold == null ? 0.35 : similarityThreshold;
        searchMode = searchMode == null ? PolicySearch.Mode.HYBRID_RERANK : searchMode;
        keywordMinCoverage = keywordMinCoverage == null ? 0.5 : keywordMinCoverage;
        rerankCandidates = rerankCandidates == null || rerankCandidates <= 0 ? 8 : rerankCandidates;
        rerankTimeout = rerankTimeout == null ? Duration.ofSeconds(5) : rerankTimeout;
    }
}
