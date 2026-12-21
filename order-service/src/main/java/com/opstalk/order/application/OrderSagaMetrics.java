package com.opstalk.order.application;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Saga 한 바퀴 시간 {@code opstalk.order.saga}: 주문이 PENDING 이 된 때({@code pendingSince}, 등록 또는 재처리)부터 재고
 * 예약 결과로 확정·보류될 때까지 (docs/11 9장).
 *
 * <p>태그 {@code result} 는 {@code confirmed}(확정) / {@code stock_short}(보류)이다. 업무 트랜잭션이 커밋된 뒤에만 기록해,
 * 롤백돼 다시 처리되는 이벤트를 두 번 세지 않는다. 히스토그램을 내보내 p95 를 Prometheus 에서 계산한다.
 */
@Component
public class OrderSagaMetrics {

    private final Timer confirmed;
    private final Timer stockShort;

    public OrderSagaMetrics(MeterRegistry registry) {
        this.confirmed = timer(registry, "confirmed");
        this.stockShort = timer(registry, "stock_short");
    }

    /** 확정: 커밋된 뒤 기록 */
    public void confirmedAfterCommit(Instant pendingSince, Instant now) {
        recordAfterCommit(confirmed, pendingSince, now);
    }

    /** 보류: 커밋된 뒤 기록 */
    public void stockShortAfterCommit(Instant pendingSince, Instant now) {
        recordAfterCommit(stockShort, pendingSince, now);
    }

    private static void recordAfterCommit(Timer timer, Instant pendingSince, Instant now) {
        if (pendingSince == null) {
            return;
        }
        Duration elapsed = Duration.between(pendingSince, now);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            timer.record(elapsed);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        timer.record(elapsed);
                    }
                });
    }

    private static Timer timer(MeterRegistry registry, String result) {
        return Timer.builder("opstalk.order.saga")
                .description("주문이 PENDING 이 된 때부터 확정·보류될 때까지")
                .tag("result", result)
                .publishPercentileHistogram()
                .register(registry);
    }
}
