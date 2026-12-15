package com.opstalk.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;

/** E2E 공통: 접속, 시나리오마다 새 품목(T-xxxxxxxx), 끝날 때 불변식 검사(예약 합계, 미발행 outbox 0), 도우미 (docs/13 3.1). */
abstract class E2ETestBase {

    static final Duration WAIT = Duration.ofSeconds(15);

    /** 거래처 OO상사 (V2 시드 첫 번째) */
    static final long CUSTOMER = 1L;

    static OpsApi api;
    static OpsDb db;

    String sku;

    @BeforeAll
    static void connect() {
        api = new OpsApi(env("E2E_BASE_URL", "http://localhost:8080"));
        api.login("operator1", "opstalk1234");
        db =
                new OpsDb(
                        env("E2E_DB_URL", "jdbc:postgresql://localhost:5432/opstalk"),
                        env("E2E_DB_USER", "postgres"),
                        System.getenv("E2E_DB_PASSWORD"));
    }

    @BeforeEach
    void newProduct() {
        sku = "T-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        db.createProduct(sku, "테스트 품목 " + sku);
    }

    @AfterEach
    void invariants() {
        // 1) 예약 합계 = RESERVED 예약 행 합 (이 테스트 품목)
        assertThat(db.reservedMismatches(sku)).as("예약 합계 불일치").isEmpty();
        // 2) 미발행 outbox 0 (릴레이가 비동기라 잠깐 기다림)
        await().atMost(WAIT).untilAsserted(() -> assertThat(db.unpublishedOutbox()).isZero());
    }

    // ── 도우미 ──────────────────────────────────────────────

    String status(long orderId) {
        return api.order(orderId).get("status").asText();
    }

    JsonNode awaitStatus(long orderId, String expected) {
        await().atMost(WAIT).untilAsserted(() -> assertThat(status(orderId)).isEqualTo(expected));
        return api.order(orderId);
    }

    /** 재고가 (reserved, onHand) 가 될 때까지 */
    void awaitStock(int reserved, int onHand) {
        await().atMost(WAIT).untilAsserted(() -> assertStock(reserved, onHand));
    }

    void assertStock(int reserved, int onHand) {
        JsonNode stock = api.stock(sku);
        assertThat(stock.get("reserved").asInt()).as("reserved").isEqualTo(reserved);
        assertThat(stock.get("onHand").asInt()).as("onHand").isEqualTo(onHand);
    }

    long lastNotificationId() {
        long last = 0;
        for (JsonNode n : api.notifications(0)) {
            last = Math.max(last, n.get("id").asLong());
        }
        return last;
    }

    List<JsonNode> notificationsOf(long afterId, long orderId) {
        return StreamSupport.stream(api.notifications(afterId).spliterator(), false)
                .filter(n -> n.hasNonNull("orderId") && n.get("orderId").asLong() == orderId)
                .toList();
    }

    String viewStatus(long orderId) {
        for (JsonNode o : api.viewOrders(sku).get("content")) {
            if (o.get("orderId").asLong() == orderId) {
                return o.get("status").asText();
            }
        }
        return null;
    }

    /** 그 주문의 알림 종류 (afterId 이후, 오래된 순) */
    List<String> notificationTypesOf(long afterId, long orderId) {
        return notificationsOf(afterId, orderId).stream()
                .map(n -> n.get("eventType").asText())
                .toList();
    }

    /** 확정까지 끝난 주문 */
    long confirmedOrder(int quantity) {
        long orderId = api.createOrder(CUSTOMER, sku, "테스트 품목", quantity);
        awaitStatus(orderId, "CONFIRMED");
        return orderId;
    }

    /** 두 작업을 최대한 동시에 출발시켜 결과를 순서대로 */
    @SafeVarargs
    static <T> List<T> concurrently(Supplier<T>... tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.length);
        try {
            CountDownLatch ready = new CountDownLatch(tasks.length);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (Supplier<T> task : tasks) {
                futures.add(
                        pool.submit(
                                () -> {
                                    ready.countDown();
                                    start.await();
                                    return task.get();
                                }));
            }
            ready.await();
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) {
                results.add(f.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
