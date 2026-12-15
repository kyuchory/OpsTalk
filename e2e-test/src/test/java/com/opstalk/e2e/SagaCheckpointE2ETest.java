package com.opstalk.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.opstalk.e2e.OpsApi.Response;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 체크포인트 1 (브랜치 15, docs/13 3장 S1~S10): 진짜 주문·재고 서비스 + 프로젝터 + 알림을 compose 로 띄우고 Gateway API 로 확인합니다.
 *
 * <p>시나리오마다 새 품목(T-xxxxxx)을 만들어 서로 섞이지 않게 하고, 끝날 때마다 불변식(예약 합계, 미발행 outbox 0)을 검사합니다.
 */
class SagaCheckpointE2ETest extends E2ETestBase {

    @Test
    void S1_가용이_충분하면_확정되고_예약이_늘고_알림과_readModel에_반영된다() {
        // given
        api.receive(sku, 50);
        long lastNotification = lastNotificationId();

        // when
        long orderId = api.createOrder(CUSTOMER, sku, "테스트 품목", 30);

        // then
        awaitStatus(orderId, "CONFIRMED");
        awaitStock(30, 50);
        await().atMost(WAIT)
                .untilAsserted(
                        () ->
                                assertThat(
                                                notificationsOf(lastNotification, orderId).stream()
                                                        .map(n -> n.get("eventType").asText()))
                                        .containsExactly("OrderConfirmed"));
        await().atMost(WAIT)
                .untilAsserted(() -> assertThat(viewStatus(orderId)).isEqualTo("CONFIRMED"));
    }

    @Test
    void S2_가용이_부족하면_보류되고_예약은_그대로다() {
        // given
        api.receive(sku, 3);

        // when
        long orderId = api.createOrder(CUSTOMER, sku, "테스트 품목", 5);

        // then
        JsonNode order = awaitStatus(orderId, "STOCK_SHORT");
        assertThat(order.get("shortReason").asText()).isEqualTo("INSUFFICIENT");
        assertStock(0, 3);
    }

    @Test
    void S3_없는_품목이면_UNKNOWN_SKU로_보류된다() {
        // when: 재고에 없는 품목 코드
        long orderId = api.createOrder(CUSTOMER, "NO-" + sku, "없는 품목", 1);

        // then
        JsonNode order = awaitStatus(orderId, "STOCK_SHORT");
        assertThat(order.get("shortReason").asText()).isEqualTo("UNKNOWN_SKU");
    }

    @Test
    void S4_가용_10개에_8개_주문_2건이_동시에_오면_하나만_확정된다() throws Exception {
        // given
        api.receive(sku, 10);

        // when
        List<Long> orderIds =
                concurrently(
                        () -> api.createOrder(CUSTOMER, sku, "테스트 품목", 8),
                        () -> api.createOrder(CUSTOMER, sku, "테스트 품목", 8));

        // then
        await().atMost(WAIT)
                .untilAsserted(
                        () ->
                                assertThat(orderIds.stream().map(id -> status(id)))
                                        .containsExactlyInAnyOrder("CONFIRMED", "STOCK_SHORT"));
        assertStock(8, 10);
    }

    @Test
    void S5_확정된_주문을_취소하면_예약이_원복된다() {
        // given
        api.receive(sku, 10);
        long orderId = api.createOrder(CUSTOMER, sku, "테스트 품목", 4);
        awaitStatus(orderId, "CONFIRMED");
        awaitStock(4, 10);

        // when
        Response r = api.cancel(orderId);

        // then
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("previousStatus").asText()).isEqualTo("CONFIRMED");
        awaitStatus(orderId, "CANCELLED");
        awaitStock(0, 10);
    }

    @Test
    void S6_대기_중_취소_직후_예약_결과가_와도_취소로_끝나고_예약이_남지_않는다() {
        // given
        api.receive(sku, 10);

        // when: 등록하자마자 취소 (예약 결과보다 취소가 먼저 처리될 수 있음)
        long orderId = api.createOrder(CUSTOMER, sku, "테스트 품목", 6);
        Response r = api.cancel(orderId);

        // then
        assertThat(r.status()).isEqualTo(200);
        awaitStatus(orderId, "CANCELLED");
        // 재고 쪽 예약 행이 정리될 때까지 (RELEASED, 또는 취소가 먼저 온 방어행 quantity 0)
        await().atMost(WAIT)
                .untilAsserted(
                        () ->
                                assertThat(db.reservationStatus(orderId))
                                        .isNotNull()
                                        .doesNotStartWith("RESERVED"));
        awaitStock(0, 10);
        assertThat(status(orderId)).isEqualTo("CANCELLED");
    }

    @Test
    void S7_보류_주문은_입고_후_재처리하면_확정된다() {
        // given: 재고 0 → 보류
        long orderId = api.createOrder(CUSTOMER, sku, "테스트 품목", 5);
        awaitStatus(orderId, "STOCK_SHORT");

        // when
        api.receive(sku, 5);
        Response r = api.retry(orderId);

        // then
        assertThat(r.status()).isEqualTo(202);
        awaitStatus(orderId, "CONFIRMED");
        awaitStock(5, 5);
    }

    @Test
    void S8_출고하면_실재고와_예약이_함께_줄어든다() {
        // given
        api.receive(sku, 10);
        long orderId = api.createOrder(CUSTOMER, sku, "테스트 품목", 3);
        awaitStatus(orderId, "CONFIRMED");

        // when
        Response r = api.ship(orderId, OpsApi.newKey());

        // then
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("status").asText()).isEqualTo("SHIPPED");
        awaitStock(0, 7);
    }

    @Test
    void S9_같은_주문을_출고와_취소로_동시에_부르면_하나만_성공하고_재고가_맞는다() throws Exception {
        // given
        api.receive(sku, 10);
        long orderId = api.createOrder(CUSTOMER, sku, "테스트 품목", 4);
        awaitStatus(orderId, "CONFIRMED");
        awaitStock(4, 10);

        // when
        List<Response> results =
                concurrently(() -> api.ship(orderId, OpsApi.newKey()), () -> api.cancel(orderId));

        // then: 하나만 200, 다른 하나는 409 (상태 위반 또는 처리 중)
        assertThat(results.stream().filter(r -> r.status() == 200)).hasSize(1);
        assertThat(results.stream().filter(r -> r.status() == 409)).hasSize(1);
        String finalStatus = status(orderId);
        assertThat(finalStatus).isIn("SHIPPED", "CANCELLED");
        if (finalStatus.equals("SHIPPED")) {
            awaitStock(0, 6);
        } else {
            awaitStock(0, 10);
        }
    }

    @Test
    void S10_같은_멱등성_키로_출고를_두_번_보내면_한_번만_차감되고_응답이_같다() throws Exception {
        // given
        api.receive(sku, 10);
        long orderId = api.createOrder(CUSTOMER, sku, "테스트 품목", 2);
        awaitStatus(orderId, "CONFIRMED");
        String key = OpsApi.newKey();

        // when
        Response first = api.ship(orderId, key);
        Response second = api.ship(orderId, key);

        // then
        assertThat(first.status()).isEqualTo(200);
        assertThat(second.status()).isEqualTo(200);
        assertThat(second.body()).isEqualTo(first.body());
        awaitStock(0, 8);
        Thread.sleep(1000); // 두 번째 요청이 늦게 반영되지 않는지 잠깐 더 봄
        assertStock(0, 8);
    }
}
