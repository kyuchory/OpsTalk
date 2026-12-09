package com.opstalk.simulator.burst;

import com.opstalk.common.trace.TraceContext;
import com.opstalk.simulator.client.OrderClient;
import com.opstalk.simulator.client.OrderClient.CreateOrder;
import com.opstalk.simulator.client.OrderClient.Customer;
import com.opstalk.simulator.client.StockClient;
import com.opstalk.simulator.client.StockClient.Stock;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

/**
 * 외부 채널 주문 몰아 넣기 (docs/06 7장, 시연용).
 *
 * <p>시작할 때 거래처·품목 이름을 한 번 조회하고(실패면 502, 아무것도 보내지 않음), 주문 N건을 intervalMs 간격으로 예약합니다. 주문마다 무작위
 * 거래처·품목·수량(1~20), 새 Idempotency-Key(UUID), channel=EXTERNAL. 재고에 없는 품목은 품목 코드를 이름으로 보냅니다(주문 서비스가
 * UNKNOWN_SKU 보류로 처리).
 *
 * <p>진행 상황은 메모리에만 둡니다(재시작하면 사라짐). 최근 {@value #KEEP}건까지.
 */
@Slf4j
@Service
public class BurstService {

    static final int KEEP = 100;
    static final int MIN_QUANTITY = 1;
    static final int MAX_QUANTITY = 20;

    private final OrderClient orders;
    private final StockClient stocks;
    private final ScheduledExecutorService scheduler;

    private final Map<String, Burst> bursts =
            Collections.synchronizedMap(
                    new LinkedHashMap<>() {
                        @Override
                        protected boolean removeEldestEntry(Map.Entry<String, Burst> eldest) {
                            return size() > KEEP;
                        }
                    });

    public BurstService(
            OrderClient orders, StockClient stocks, ScheduledExecutorService burstScheduler) {
        this.orders = orders;
        this.stocks = stocks;
        this.scheduler = burstScheduler;
    }

    public BurstAccepted start(int count, List<String> skus, int intervalMs) {
        List<String> distinctSkus = skus.stream().map(String::strip).distinct().toList();
        List<Customer> customers = loadCustomers();
        Map<String, String> names = loadProductNames(distinctSkus);

        String burstId = "b-" + UUID.randomUUID().toString().substring(0, 8);
        Burst burst = new Burst(count);
        bursts.put(burstId, burst);
        String traceId = TraceContext.currentTraceId();
        log.info(
                "시뮬레이션 시작 burstId={} count={} skus={} intervalMs={}",
                burstId,
                count,
                distinctSkus,
                intervalMs);

        for (int i = 0; i < count; i++) {
            scheduler.schedule(
                    () -> sendOne(burstId, burst, customers, distinctSkus, names, traceId),
                    (long) i * intervalMs,
                    TimeUnit.MILLISECONDS);
        }
        return new BurstAccepted(burstId, count);
    }

    public BurstProgress progress(String burstId) {
        Burst burst = bursts.get(burstId);
        if (burst == null) {
            throw new BurstNotFoundException(burstId);
        }
        return burst.progress();
    }

    private void sendOne(
            String burstId,
            Burst burst,
            List<Customer> customers,
            List<String> skus,
            Map<String, String> names,
            String traceId) {
        try (var ignored = TraceContext.open(traceId)) {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            Customer customer = customers.get(random.nextInt(customers.size()));
            String sku = skus.get(random.nextInt(skus.size()));
            CreateOrder order =
                    new CreateOrder(
                            customer.customerId(),
                            sku,
                            names.getOrDefault(sku, sku),
                            random.nextInt(MIN_QUANTITY, MAX_QUANTITY + 1));
            try {
                orders.create(order, UUID.randomUUID().toString());
                burst.sent.incrementAndGet();
            } catch (RestClientException e) {
                burst.failed.incrementAndGet();
                log.warn("시뮬레이션 주문 실패 burstId={} order={} cause={}", burstId, order, e.toString());
            }
            if (burst.progress().done()) {
                log.info("시뮬레이션 끝 burstId={} {}", burstId, burst.progress());
            }
        }
    }

    private List<Customer> loadCustomers() {
        List<Customer> customers;
        try {
            customers = orders.customers();
        } catch (RestClientException e) {
            throw new SimulatorDownstreamException("주문 서비스에서 거래처를 가져오지 못했습니다.", e);
        }
        if (customers.isEmpty()) {
            throw new SimulatorDownstreamException("주문 서비스에 거래처가 없습니다.", null);
        }
        return customers;
    }

    private Map<String, String> loadProductNames(List<String> skus) {
        try {
            return stocks.stocks(skus).stream()
                    .collect(Collectors.toMap(Stock::sku, Stock::productName, (a, b) -> a));
        } catch (RestClientException e) {
            throw new SimulatorDownstreamException("재고 서비스에서 품목을 가져오지 못했습니다.", e);
        }
    }

    /** 한 번의 시뮬레이션 */
    private static final class Burst {
        private final int requested;
        private final AtomicInteger sent = new AtomicInteger();
        private final AtomicInteger failed = new AtomicInteger();

        Burst(int requested) {
            this.requested = requested;
        }

        BurstProgress progress() {
            return new BurstProgress(requested, sent.get(), failed.get());
        }
    }
}
