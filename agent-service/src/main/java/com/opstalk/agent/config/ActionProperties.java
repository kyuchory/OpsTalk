package com.opstalk.agent.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 확인 후 실행 설정 (docs/08 7장).
 *
 * @param ttl 제안 후 확인할 수 있는 시간. 지나면 EXPIRED
 * @param maxItems 카드 한 장의 최대 항목 수 (화면·LLM 토큰 부담)
 * @param sweepInterval 만료 정리·EXECUTING 잔류 복구 스케줄러 주기
 * @param stuckAfter 이보다 오래 EXECUTING 이면 실행 중 서버가 죽은 것으로 보고 복구. 정상 실행 최대 시간(항목 수 × (연결 대기 + 응답 대기) =
 *     50 × 7초 ≈ 6분)보다 길어야 함
 */
@ConfigurationProperties("agent.action")
public record ActionProperties(
        Duration ttl, int maxItems, Duration sweepInterval, Duration stuckAfter) {

    public ActionProperties {
        ttl = ttl == null ? Duration.ofMinutes(5) : ttl;
        maxItems = maxItems <= 0 ? 50 : maxItems;
        sweepInterval = sweepInterval == null ? Duration.ofMinutes(1) : sweepInterval;
        stuckAfter = stuckAfter == null ? Duration.ofMinutes(10) : stuckAfter;
    }
}
