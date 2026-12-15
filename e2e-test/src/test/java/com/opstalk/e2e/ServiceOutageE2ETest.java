package com.opstalk.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 체크포인트 2 (브랜치 31): 서비스를 실제로 멈췄다 켜는 장애 시나리오 (docs/13 3장 S11, docs/05 장애 흐름). 테스트가 실패해도 멈춘 서비스는 다시
 * 켭니다.
 */
class ServiceOutageE2ETest extends E2ETestBase {

    /** 타임아웃 스캔 주기(1분) + 여유 */
    private static final Duration TIMEOUT_SCAN = Duration.ofSeconds(90);

    /** 다시 켠 서비스가 파티션을 받아 밀린 이벤트를 처리할 때까지 */
    private static final Duration RECOVERY = Duration.ofSeconds(60);

    private final ServiceContainer stock = new ServiceContainer("stock-service");
    private final ServiceContainer notification = new ServiceContainer("notification-service");

    @BeforeEach
    void servicesUp() {
        assertThat(stock.running()).as("stock-service 가 healthy").isTrue();
        assertThat(notification.running()).as("notification-service 가 healthy").isTrue();
    }

    @AfterEach
    void restore() {
        stock.start();
        notification.start();
    }

    @Test
    void S11_재고_서비스가_멈춰_10분이_지나면_TIMEOUT이고_복구_후_예약이_남지_않는다() {
        // given
        api.receive(sku, 10);
        stock.stop();
        long orderId = api.createOrder(CUSTOMER, sku, "테스트 품목", 4);

        // when: 10분을 기다리는 대신 대기 시작 시각을 11분 전으로
        db.agePending(orderId, 11);

        // then
        await().atMost(TIMEOUT_SCAN)
                .untilAsserted(() -> assertThat(status(orderId)).isEqualTo("TIMEOUT"));

        // when: 복구하면 밀린 OrderCreated(예약) → OrderCancelled(해제) 를 차례로 처리
        stock.start();

        // then
        await().atMost(RECOVERY)
                .untilAsserted(
                        () -> assertThat(db.reservationStatus(orderId)).startsWith("RELEASED"));
        awaitStock(0, 10);
        assertThat(status(orderId)).isEqualTo("TIMEOUT");
        await().atMost(WAIT)
                .untilAsserted(() -> assertThat(viewStatus(orderId)).isEqualTo("TIMEOUT"));
    }

    @Test
    void 재고_서비스가_멈춰도_주문은_접수되고_복구하면_확정된다() {
        // given
        api.receive(sku, 10);
        stock.stop();

        // when
        long orderId = api.createOrder(CUSTOMER, sku, "테스트 품목", 4);

        // then: 접수는 되고 예약 결과를 기다림
        await().during(Duration.ofSeconds(3))
                .atMost(WAIT)
                .untilAsserted(() -> assertThat(status(orderId)).isEqualTo("PENDING"));

        // when
        stock.start();

        // then
        await().atMost(RECOVERY)
                .untilAsserted(() -> assertThat(status(orderId)).isEqualTo("CONFIRMED"));
        awaitStock(4, 10);
    }

    @Test
    void 알림_서비스가_멈춰도_주문은_확정되고_복구하면_밀린_알림이_한_번씩_온다() {
        // given
        api.receive(sku, 10);
        long lastNotification = lastNotificationId();
        notification.stop();

        // when
        long orderId = confirmedOrder(4);
        assertThat(api.ship(orderId, OpsApi.newKey()).status()).isEqualTo(200);
        awaitStock(0, 6);

        // when
        notification.start();

        // then
        await().atMost(RECOVERY)
                .untilAsserted(
                        () ->
                                assertThat(notificationTypesOf(lastNotification, orderId))
                                        .containsExactly("OrderConfirmed", "OrderShipped"));
    }
}
