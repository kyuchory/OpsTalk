package com.opstalk.stock.infra;

import com.opstalk.stock.application.StockCommandService;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 시연용 초기 재고 (docs/09 6장). SQL 로 수량을 바로 넣으면 이벤트가 없어 readModel 이 비므로, 입고 로직으로 넣어 StockReceived 가 나가게
 * 합니다. 입고 이력이 비어 있을 때만 실행합니다.
 *
 * <p>테스트에서는 {@code stock.seed.enabled=false} 로 끕니다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
        prefix = "stock.seed",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
public class StockSeedRunner implements ApplicationRunner {

    /** A-100: 20, B-200: 5, C-300: 300, D-400: 0 (입고 없음) */
    static final Map<String, Integer> INITIAL_STOCK = initialStock();

    private final StockCommandService stockCommandService;

    @Override
    public void run(ApplicationArguments args) {
        if (stockCommandService.seedIfEmpty(INITIAL_STOCK)) {
            log.info("초기 재고 입고 완료 {}", INITIAL_STOCK);
        }
    }

    private static Map<String, Integer> initialStock() {
        Map<String, Integer> stock = new LinkedHashMap<>();
        stock.put("A-100", 20);
        stock.put("B-200", 5);
        stock.put("C-300", 300);
        return stock;
    }
}
