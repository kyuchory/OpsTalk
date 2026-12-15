package com.opstalk.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.opstalk.e2e.OpsApi.Response;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 체크포인트 2 (브랜치 31, docs/13 3장 S14·S15): 확인 카드 실행. LLM 을 거치지 않도록 카드는 DB 에 직접 만들고, 확인부터는 실제 API 로
 * 합니다.
 */
class ActionConfirmE2ETest extends E2ETestBase {

    /** operator1 (gateway application.yml) */
    private static final long OPERATOR = 1L;

    @Test
    void S14_확인을_동시에_두_번_누르면_한_번만_실행되고_다른_하나는_409다() throws Exception {
        // given
        api.receive(sku, 10);
        long orderId = confirmedOrder(4);
        UUID actionId = db.createShipAction(OPERATOR, orderId);

        // when: 서로 다른 멱등성 키 (다른 탭에서 누른 경우)
        List<Response> results =
                concurrently(() -> api.confirmAction(actionId), () -> api.confirmAction(actionId));

        // then
        assertThat(results).extracting(Response::status).containsExactlyInAnyOrder(200, 409);
        Response rejected =
                results.stream().filter(r -> r.status() == 409).findFirst().orElseThrow();
        assertThat(rejected.body().get("code").asText()).isEqualTo("ACTION_ALREADY_HANDLED");
        assertThat(api.action(actionId).get("status").asText()).isEqualTo("DONE");
        awaitStatus(orderId, "SHIPPED");
        awaitStock(0, 6);
        assertThat(db.orderEvents(orderId)).containsOnlyOnce("OrderShipped");
    }

    @Test
    void S15_일부_항목이_상태_위반이면_PARTIAL이고_다시_시도해도_그_항목만_실패로_남는다() {
        // given: 카드를 만든 뒤 두 번째 주문이 취소됨
        api.receive(sku, 10);
        long shippable = confirmedOrder(3);
        long cancelled = confirmedOrder(2);
        UUID actionId = db.createShipAction(OPERATOR, shippable, cancelled);
        assertThat(api.cancel(cancelled).status()).isEqualTo(200);

        // when
        Response confirmed = api.confirmAction(actionId);

        // then
        assertPartial(confirmed);

        // when: 실패 항목 다시 시도
        Response retried = api.retryFailedAction(actionId);

        // then: 상태 위반은 다시 해도 실패, 성공한 항목은 다시 실행하지 않음
        assertPartial(retried);
        awaitStatus(shippable, "SHIPPED");
        awaitStatus(cancelled, "CANCELLED");
        awaitStock(0, 7);
        assertThat(db.orderEvents(shippable)).containsOnlyOnce("OrderShipped");
    }

    private static void assertPartial(Response r) {
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("status").asText()).isEqualTo("PARTIAL");
        JsonNode items = r.body().get("items");
        assertThat(items.get(0).get("status").asText()).isEqualTo("DONE");
        assertThat(items.get(1).get("status").asText()).isEqualTo("FAILED");
        assertThat(items.get(1).get("errorCode").asText()).isEqualTo("INVALID_ORDER_STATE");
    }
}
