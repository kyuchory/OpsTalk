package com.opstalk.order.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.order.PostgresTestContainer;
import com.opstalk.order.domain.Customer;
import com.opstalk.order.domain.Order;
import com.opstalk.order.domain.OrderFixtures;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 주문 행 잠금 (docs/07 3장, docs/12 07 "findByIdForUpdate 3초"). 실제 PostgreSQL + Flyway 스키마.
 *
 * <p>트랜잭션 두 개가 겹쳐야 하므로 테스트 트랜잭션을 쓰지 않고, 각 트랜잭션을 직접 엽니다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestContainer.class)
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class OrderRepositoryIntegrationTest {

    @Autowired OrderRepository orders;
    @Autowired CustomerRepository customers;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactionManager;

    TransactionTemplate tx;
    long orderId;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
        jdbc.update("DELETE FROM orders");
        Customer customer = customers.findAll().get(0); // V2 시드
        orderId = orders.save(OrderFixtures.pending(customer)).getOrderId();
    }

    @Test
    void 다른_트랜잭션이_잠근_주문은_3초_기다린_뒤_실패한다() throws Exception {
        // given: 첫 트랜잭션이 주문을 잠그고 놓지 않음
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = holdLock(locked, release);
        assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();

        try {
            // when: 두 번째 트랜잭션이 같은 주문을 잠그려 함
            long started = System.nanoTime();
            assertThatThrownBy(
                            () ->
                                    tx.executeWithoutResult(
                                            status -> orders.findByIdForUpdate(orderId)))
                    // then: 한도 없이 기다리지 않고 약 3초 뒤 잠금 실패
                    .isInstanceOf(PessimisticLockingFailureException.class);
            Duration waited = Duration.ofNanos(System.nanoTime() - started);
            assertThat(waited).isBetween(Duration.ofMillis(2500), Duration.ofSeconds(6));
        } finally {
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void 잠금이_풀리면_기다리던_쪽이_바뀐_최신_상태를_본다() throws Exception {
        // given: 첫 트랜잭션이 잠근 채 확정하고, 신호를 받을 때까지 커밋하지 않음
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> confirmer =
                CompletableFuture.runAsync(
                        () ->
                                tx.executeWithoutResult(
                                        status -> {
                                            Order order =
                                                    orders.findByIdForUpdate(orderId).orElseThrow();
                                            order.confirm(OrderFixtures.CREATED_AT);
                                            locked.countDown();
                                            awaitQuietly(release);
                                        }));
        assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();

        // when: 두 번째 트랜잭션이 잠금을 기다리는 것을 확인한 뒤 첫 트랜잭션을 커밋
        CompletableFuture<OrderStatus> waiter =
                CompletableFuture.supplyAsync(
                        () ->
                                tx.execute(
                                        status ->
                                                orders.findByIdForUpdate(orderId)
                                                        .orElseThrow()
                                                        .getStatus()));
        await().atMost(Duration.ofSeconds(2)).until(() -> sessionsWaitingForLock() > 0);
        release.countDown();

        // then: 잠그기 전 값(PENDING)이 아니라 커밋된 값
        confirmer.get(10, TimeUnit.SECONDS);
        assertThat(waiter.get(10, TimeUnit.SECONDS)).isEqualTo(OrderStatus.CONFIRMED);
    }

    @Test
    void 잠근_뒤에는_대기_한도가_원래대로_돌아온다() {
        // when: 같은 트랜잭션에서 잠근 뒤의 lock_timeout
        String lockTimeout =
                tx.execute(
                        status -> {
                            orders.findByIdForUpdate(orderId);
                            return jdbc.queryForObject("SHOW lock_timeout", String.class);
                        });

        // then: 같은 트랜잭션의 다른 문장(outbox 기록 등)에는 3초 한도가 걸리지 않음
        assertThat(lockTimeout).isEqualTo("0");
    }

    @Test
    void 없는_주문을_잠그면_빈_값을_돌려준다() {
        // when
        boolean found = tx.execute(status -> orders.findByIdForUpdate(-1L).isPresent());

        // then
        assertThat(found).isFalse();
    }

    private CompletableFuture<Void> holdLock(CountDownLatch locked, CountDownLatch release) {
        return CompletableFuture.runAsync(
                () ->
                        tx.executeWithoutResult(
                                status -> {
                                    orders.findByIdForUpdate(orderId).orElseThrow();
                                    locked.countDown();
                                    awaitQuietly(release);
                                }));
    }

    // 잠금을 쥔 채 기다리는 쪽 스레드. 테스트가 끝나면 release 로 풀어 줌
    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private int sessionsWaitingForLock() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'",
                Integer.class);
    }
}
