package com.opstalk.stock.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.opstalk.stock.PostgresTestContainer;
import com.opstalk.stock.domain.StockNumbers;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 재고 조건부 UPDATE 4종 (docs/07 4장, docs/12 09 "DB 테스트"). 실제 PostgreSQL + Flyway V1·V2 스키마.
 *
 * <p>동시성 검사를 위해 테스트 트랜잭션을 쓰지 않고(각 문장 자동 커밋) 매번 재고를 초기화합니다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestContainer.class)
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class StockRepositoryIntegrationTest {

    static final String SKU = "A-100";

    @Autowired StockRepository stockRepository;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void resetStock() {
        jdbc.update("UPDATE stock SET on_hand = 0, reserved = 0, version = 0");
    }

    @Test
    void 입고하면_실재고가_늘고_버전이_오른다() {
        // when
        StockNumbers numbers = stockRepository.receive(SKU, 50).orElseThrow();

        // then
        assertThat(numbers).isEqualTo(new StockNumbers(50, 0, 1));
        assertThat(numbers.available()).isEqualTo(50);
    }

    @Test
    void 가용이_충분하면_예약하고_변경_후_수치를_돌려준다() {
        // given
        stockRepository.receive(SKU, 10);

        // when
        Optional<StockNumbers> result = stockRepository.reserveIfAvailable(SKU, 8);

        // then
        assertThat(result).contains(new StockNumbers(10, 8, 2));
    }

    @Test
    void 가용이_부족하면_0행이고_재고는_그대로다() {
        // given
        stockRepository.receive(SKU, 10);
        stockRepository.reserveIfAvailable(SKU, 8);

        // when
        Optional<StockNumbers> result = stockRepository.reserveIfAvailable(SKU, 3);

        // then
        assertThat(result).isEmpty();
        assertThat(stockRepository.findById(SKU).orElseThrow())
                .extracting("onHand", "reserved", "version")
                .containsExactly(10, 8, 2L);
    }

    @Test
    void 가용_10에_8개_예약_2건이_동시에_와도_1건만_성공한다() throws Exception {
        // given
        stockRepository.receive(SKU, 10);
        CountDownLatch start = new CountDownLatch(1);
        Callable<Optional<StockNumbers>> reserve8 =
                () -> {
                    start.await();
                    return stockRepository.reserveIfAvailable(SKU, 8);
                };

        // when
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Optional<StockNumbers>> results = new ArrayList<>();
        try {
            List<Future<Optional<StockNumbers>>> futures =
                    List.of(pool.submit(reserve8), pool.submit(reserve8));
            start.countDown();
            for (Future<Optional<StockNumbers>> f : futures) {
                results.add(f.get(10, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        // then: 하나는 성공, 하나는 0행 (docs/13 S4)
        assertThat(results).filteredOn(Optional::isPresent).hasSize(1);
        assertThat(stockRepository.findById(SKU).orElseThrow().getReserved()).isEqualTo(8);
    }

    @Test
    void 출고는_실재고와_예약을_함께_줄인다() {
        // given
        stockRepository.receive(SKU, 10);
        stockRepository.reserveIfAvailable(SKU, 4);

        // when
        StockNumbers numbers = stockRepository.ship(SKU, 4).orElseThrow();

        // then
        assertThat(numbers).isEqualTo(new StockNumbers(6, 0, 3));
    }

    @Test
    void 해제는_예약만_줄인다() {
        // given
        stockRepository.receive(SKU, 10);
        stockRepository.reserveIfAvailable(SKU, 4);

        // when
        StockNumbers numbers = stockRepository.release(SKU, 4).orElseThrow();

        // then
        assertThat(numbers).isEqualTo(new StockNumbers(10, 0, 3));
    }

    @Test
    void 예약보다_많이_해제하면_CHECK_제약이_막는다() {
        // given
        stockRepository.receive(SKU, 10);
        stockRepository.reserveIfAvailable(SKU, 2);

        // when & then: reserved 가 음수가 될 수 없음
        assertThatThrownBy(() -> stockRepository.release(SKU, 3))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void 예약보다_많이_출고하면_CHECK_제약이_막는다() {
        // given
        stockRepository.receive(SKU, 10);
        stockRepository.reserveIfAvailable(SKU, 2);

        // when & then
        assertThatThrownBy(() -> stockRepository.ship(SKU, 3))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void 실재고보다_많이_예약하도록_직접_바꿔도_CHECK_제약이_막는다() {
        // given
        stockRepository.receive(SKU, 5);

        // when & then: 코드 실수로 조건 없이 올려도 DB 가 마지막 방어선 (reserved <= on_hand)
        assertThatThrownBy(() -> jdbc.update("UPDATE stock SET reserved = 6 WHERE sku = ?", SKU))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void 없는_품목은_빈_결과() {
        assertThat(stockRepository.receive("NO-SKU", 1)).isEmpty();
        assertThat(stockRepository.reserveIfAvailable("NO-SKU", 1)).isEmpty();
        assertThat(stockRepository.release("NO-SKU", 1)).isEmpty();
        assertThat(stockRepository.ship("NO-SKU", 1)).isEmpty();
    }
}
