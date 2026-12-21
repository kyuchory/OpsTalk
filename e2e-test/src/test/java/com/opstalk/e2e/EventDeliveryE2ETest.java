package com.opstalk.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 체크포인트 2 (브랜치 31, docs/13 3장 S12·S13): 이벤트가 두 번 오거나 늦게 와도 결과가 같은지 */
class EventDeliveryE2ETest extends E2ETestBase {

    @Test
    void S12_같은_이벤트가_다시_와도_모든_구독자에서_한_번만_반영된다() {
        // given
        api.receive(sku, 10);
        long lastNotification = lastNotificationId();
        long orderId = confirmedOrder(3);
        await().atMost(WAIT)
                .untilAsserted(
                        () ->
                                assertThat(notificationTypesOf(lastNotification, orderId))
                                        .containsExactly("OrderConfirmed"));

        // when: 이 주문의 이벤트(OrderCreated·StockReserved·OrderConfirmed)를 같은 eventId 로 다시 보냄
        assertThat(db.republish(orderId)).isEqualTo(3);
        await().atMost(WAIT).untilAsserted(() -> assertThat(db.unpublishedOutbox()).isZero());

        // 같은 키(= 같은 파티션)의 다음 이벤트가 반영됐으면 앞의 중복도 이미 지나간 것
        assertThat(api.ship(orderId, OpsApi.newKey()).status()).isEqualTo(200);
        awaitStock(0, 7);
        await().atMost(WAIT)
                .untilAsserted(() -> assertThat(viewStatus(orderId)).isEqualTo("SHIPPED"));
        await().atMost(WAIT).untilAsserted(() -> assertViewStock(0, 7));

        // then: 알림은 종류마다 1건, 두 서비스가 새로 발행한 이벤트도 없음
        await().atMost(WAIT)
                .untilAsserted(
                        () ->
                                assertThat(notificationTypesOf(lastNotification, orderId))
                                        .containsExactly("OrderConfirmed", "OrderShipped"));
        assertThat(db.orderEvents(orderId))
                .containsExactly("OrderCreated", "OrderConfirmed", "OrderShipped");
        assertThat(db.stockEvents(orderId)).containsExactly("StockReserved", "StockShipped");
    }

    @Test
    void S13_옛_재고_이벤트가_늦게_와도_readModel은_최신_수치를_유지한다() {
        // given: 입고(reserved 0) → 예약(reserved 3) 까지 반영
        api.receive(sku, 10);
        confirmedOrder(3);
        await().atMost(WAIT).untilAsserted(() -> assertViewStock(3, 10));

        // when: 입고 시점의 수치(reserved 0)가 늦게 도착
        UUID late = db.sendOldReceiptLate(sku);
        await().atMost(WAIT).until(() -> db.projected(late));

        // then
        assertViewStock(3, 10);
        assertStock(3, 10);
    }

    private void assertViewStock(int reserved, int onHand) {
        JsonNode row = api.viewStock(sku);
        assertThat(row).as("재고 현황").isNotNull();
        assertThat(row.get("reserved").asInt()).as("현황 reserved").isEqualTo(reserved);
        assertThat(row.get("onHand").asInt()).as("현황 onHand").isEqualTo(onHand);
    }
}
