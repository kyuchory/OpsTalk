package com.opstalk.common.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.opstalk.common.ContractDocs;
import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * docs/12 06 완료 기준 4개 + 경계 상황. 실제 PostgreSQL 에서 검사합니다 (락 대기 동작이 DB 에 달려 있으므로).
 *
 * <p>테이블은 docs/ddl/common-tables.sql 을 그대로 실행해 만듭니다. DDL 이 바뀌면 이 테스트도 다시 돕니다.
 */
@Testcontainers
@SpringBootTest(
        classes = IdempotencyExecutorTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"opstalk.idempotency.enabled=true", "opstalk.idempotency.lock-timeout=1s"})
class IdempotencyExecutorTest {

    @Container @ServiceConnection
    static PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>(
                    DockerImageName.parse("pgvector/pgvector:pg16")
                            .asCompatibleSubstituteFor("postgres"));

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestApp {}

    record ShipRequest(long orderId, String memo) {}

    record ShipResult(long orderId, String status, int executionNo) {}

    static class TestBusinessException extends BusinessException {
        TestBusinessException() {
            super(ErrorCode.INVALID_ORDER_STATE, "주문 1023은(는) SHIPPED 상태라 SHIP 할 수 없습니다.");
        }
    }

    @Autowired IdempotencyExecutor executor;
    @Autowired IdempotencyProperties properties;
    @Autowired JdbcTemplate jdbc;

    /** 업무 로직이 실행된 횟수 */
    final AtomicInteger executions = new AtomicInteger();

    @BeforeAll
    static void createTables(@Autowired JdbcTemplate jdbc) throws Exception {
        jdbc.execute(ContractDocs.read("ddl/common-tables.sql"));
    }

    @BeforeEach
    @AfterEach
    void clear() {
        jdbc.update("DELETE FROM idempotency_record");
    }

    // ---- 완료 기준 4개 (docs/12) ----

    @Test
    void 같은_키로_두_번_보내면_업무는_한_번만_실행되고_같은_응답을_받는다() {
        ResponseEntity<ShipResult> first = ship("k-1", new ShipRequest(1023, null));
        ResponseEntity<ShipResult> second = ship("k-1", new ShipRequest(1023, null));

        assertThat(executions).hasValue(1);
        assertThat(second.getStatusCode()).isEqualTo(first.getStatusCode());
        assertThat(second.getBody()).isEqualTo(first.getBody());
        assertThat(first.getHeaders().containsKey(IdempotencyExecutor.REPLAYED_HEADER)).isFalse();
        assertThat(second.getHeaders().getFirst(IdempotencyExecutor.REPLAYED_HEADER))
                .isEqualTo("true");
    }

    @Test
    void 같은_키로_동시에_두_번_보내도_업무는_한_번만_실행된다() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        Callable<ResponseEntity<ShipResult>> call =
                () -> {
                    start.await();
                    return ship(
                            "k-concurrent", new ShipRequest(1023, null), Duration.ofMillis(300));
                };

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ResponseEntity<ShipResult>> a = pool.submit(call);
            Future<ResponseEntity<ShipResult>> b = pool.submit(call);
            start.countDown();

            ResponseEntity<ShipResult> ra = a.get(10, TimeUnit.SECONDS);
            ResponseEntity<ShipResult> rb = b.get(10, TimeUnit.SECONDS);

            assertThat(executions).hasValue(1);
            assertThat(ra.getBody()).isEqualTo(rb.getBody());
            // 한쪽은 실행, 한쪽은 첫 요청의 커밋을 기다렸다가 저장된 응답을 받음
            assertThat(
                            List.of(ra, rb).stream()
                                    .filter(
                                            r ->
                                                    r.getHeaders()
                                                            .containsKey(
                                                                    IdempotencyExecutor
                                                                            .REPLAYED_HEADER))
                                    .count())
                    .isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void 같은_키로_다른_내용을_보내면_422() {
        ship("k-2", new ShipRequest(1023, null));

        assertThatThrownBy(() -> ship("k-2", new ShipRequest(1024, null)))
                .isInstanceOf(IdempotencyKeyReusedException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.IDEMPOTENCY_KEY_REUSED);
        assertThat(executions).hasValue(1);
    }

    @Test
    void 업무_예외가_난_뒤_같은_키로_보내면_다시_실행된다() {
        assertThatThrownBy(
                        () ->
                                executor.execute(
                                        "k-3",
                                        post("/orders/1023/ship"),
                                        new ShipRequest(1023, null),
                                        ShipResult.class,
                                        () -> {
                                            executions.incrementAndGet();
                                            throw new TestBusinessException();
                                        }))
                .isInstanceOf(TestBusinessException.class);
        assertThat(recordCount("k-3")).isZero(); // 자리표시도 함께 롤백

        ResponseEntity<ShipResult> retried = ship("k-3", new ShipRequest(1023, null));

        assertThat(executions).hasValue(2);
        assertThat(retried.getBody().executionNo()).isEqualTo(2);
    }

    // ---- 경계 상황 ----

    @Test
    void 키가_없으면_400_IDEMPOTENCY_KEY_REQUIRED() {
        assertThatThrownBy(() -> ship(null, new ShipRequest(1023, null)))
                .isInstanceOf(IdempotencyKeyRequiredException.class);
        assertThatThrownBy(() -> ship(" ", new ShipRequest(1023, null)))
                .isInstanceOf(IdempotencyKeyRequiredException.class);
        assertThat(executions).hasValue(0);
    }

    @Test
    void 키가_100자를_넘으면_400() {
        assertThatThrownBy(() -> ship("k".repeat(101), new ShipRequest(1023, null)))
                .isInstanceOf(InvalidIdempotencyKeyException.class);
    }

    @Test
    void 같은_키로_다른_API를_부르면_422() {
        ship("k-4", new ShipRequest(1023, null));

        assertThatThrownBy(
                        () ->
                                executor.execute(
                                        "k-4",
                                        post("/orders/1023/cancel"),
                                        new ShipRequest(1023, null),
                                        ShipResult.class,
                                        this::okResult))
                .isInstanceOf(IdempotencyKeyReusedException.class);
    }

    @Test
    void 맵_순서가_달라도_같은_내용이면_같은_요청이다() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("orderId", 1023);
        a.put("memo", "급함");
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("memo", "급함");
        b.put("orderId", 1023);

        executor.execute("k-5", post("/orders/1023/ship"), a, ShipResult.class, this::okResult);
        ResponseEntity<ShipResult> replayed =
                executor.execute(
                        "k-5", post("/orders/1023/ship"), b, ShipResult.class, this::okResult);

        assertThat(executions).hasValue(1);
        assertThat(replayed.getHeaders().getFirst(IdempotencyExecutor.REPLAYED_HEADER))
                .isEqualTo("true");
    }

    @Test
    void 성공이_아닌_응답은_저장하지_않는다() {
        executor.execute(
                "k-6",
                post("/orders/1023/ship"),
                new ShipRequest(1023, null),
                ShipResult.class,
                () -> {
                    executions.incrementAndGet();
                    return ResponseEntity.status(409).build();
                });

        assertThat(recordCount("k-6")).isZero();
    }

    @Test
    void 첫_요청이_너무_오래_걸리면_두_번째_요청은_409() throws Exception {
        CountDownLatch firstStarted = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> slow =
                    pool.submit(
                            () ->
                                    executor.execute(
                                            "k-7",
                                            post("/orders/1023/ship"),
                                            new ShipRequest(1023, null),
                                            ShipResult.class,
                                            () -> {
                                                firstStarted.countDown();
                                                sleep(Duration.ofSeconds(3)); // lock-timeout(1s) 초과
                                                return okResult();
                                            }));
            firstStarted.await(5, TimeUnit.SECONDS);

            assertThatThrownBy(() -> ship("k-7", new ShipRequest(1023, null)))
                    .isInstanceOf(IdempotencyInProgressException.class);

            slow.get(10, TimeUnit.SECONDS);
            assertThat(recordCount("k-7")).isEqualTo(1); // 첫 요청은 정상 완료
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void 보관_기간이_지난_기록만_정리한다() {
        ship("old", new ShipRequest(1, null));
        ship("new", new ShipRequest(2, null));
        jdbc.update(
                "UPDATE idempotency_record SET created_at = now() - interval '25 hours'"
                        + " WHERE idempotency_key = 'old'");

        Clock now = Clock.fixed(Instant.now(), ZoneOffset.UTC);
        int deleted = new IdempotencyCleaner(jdbc, now, properties).deleteExpired();

        assertThat(deleted).isEqualTo(1);
        assertThat(recordCount("old")).isZero();
        assertThat(recordCount("new")).isEqualTo(1);
    }

    // ---- 도우미 ----

    private ResponseEntity<ShipResult> ship(String key, ShipRequest body) {
        return ship(key, body, Duration.ZERO);
    }

    private ResponseEntity<ShipResult> ship(String key, ShipRequest body, Duration delay) {
        return executor.execute(
                key,
                post("/orders/" + body.orderId() + "/ship"),
                body,
                ShipResult.class,
                () -> {
                    sleep(delay);
                    return okResult();
                });
    }

    private ResponseEntity<ShipResult> okResult() {
        int no = executions.incrementAndGet();
        return ResponseEntity.ok(new ShipResult(1023, "SHIPPED", no));
    }

    private static MockHttpServletRequest post(String path) {
        return new MockHttpServletRequest("POST", path);
    }

    private int recordCount(String key) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE idempotency_key = ?",
                Integer.class,
                key);
    }

    private static void sleep(Duration d) {
        try {
            Thread.sleep(d);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
