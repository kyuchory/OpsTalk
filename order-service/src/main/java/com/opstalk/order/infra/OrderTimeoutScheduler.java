package com.opstalk.order.infra;

import com.opstalk.common.trace.TraceContext;
import com.opstalk.order.application.OrderTimeoutService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 1분마다 타임아웃 후보를 찾아 한 건씩 처리합니다 (docs/05 7장). 한 건이 실패해도(잠금 대기 초과 등) 나머지는 계속하고, 실패한 건은 다음 주기에 다시 후보가
 * 됩니다.
 *
 * <p>테스트 프로필에서는 끕니다({@code order.timeout.scheduler-enabled=false}). 테스트 주문은 과거 시각으로 만들어져 모두 후보가 되기
 * 때문입니다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
        name = "order.timeout.scheduler-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class OrderTimeoutScheduler {

    private final OrderTimeoutService orderTimeoutService;

    @Scheduled(fixedDelayString = "${order.timeout.scan-interval:1m}")
    public void run() {
        try (var ignored = TraceContext.open(TraceContext.newTraceId())) {
            List<Long> candidates = orderTimeoutService.findCandidates();
            int timedOut = 0;
            for (long orderId : candidates) {
                try {
                    if (orderTimeoutService.timeout(orderId)) {
                        timedOut++;
                    }
                } catch (Exception e) {
                    // 스케줄러 경계 (docs/14): 이 건만 건너뛰고 다음 주기에 다시 시도
                    log.warn("주문 타임아웃 처리 실패, 다음 주기에 재시도 orderId={}", orderId, e);
                }
            }
            if (!candidates.isEmpty()) {
                log.info("타임아웃 스캔 candidates={} timedOut={}", candidates.size(), timedOut);
            }
        } catch (Exception e) {
            log.error("타임아웃 스캔 실패", e);
        }
    }
}
