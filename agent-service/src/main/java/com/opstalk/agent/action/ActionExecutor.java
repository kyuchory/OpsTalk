package com.opstalk.agent.action;

import com.opstalk.agent.client.OrderClient;
import com.opstalk.agent.client.ServiceErrorException;
import com.opstalk.agent.client.StockClient;
import com.opstalk.common.web.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 확인 2단계: 항목마다 주문·재고 서비스 쓰기 API 를 부릅니다 (docs/08 7.2). <b>트랜잭션 밖에서</b> 호출됩니다 (docs/07 5장).
 *
 * <p>항목 하나가 실패해도 나머지는 계속 실행하고, 실패는 예외가 아니라 항목 결과로 돌려줍니다. 서비스가 상태를 다시 검사하므로(10장 "실행 시 서비스가 재검사") 제안
 * 이후 바뀐 주문은 여기서 INVALID_ORDER_STATE 등으로 실패합니다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ActionExecutor {

    private final OrderClient orderClient;
    private final StockClient stockClient;

    public List<ItemResult> execute(ExecutionPlan plan) {
        List<ItemResult> results = new ArrayList<>();
        for (ItemRun item : plan.items()) {
            results.add(executeOne(plan, item));
        }
        return results;
    }

    private ItemResult executeOne(ExecutionPlan plan, ItemRun item) {
        String key = plan.keyOf(item);
        long operator = plan.operatorId();
        ItemParams p = item.params();
        try {
            String ref =
                    switch (plan.actionType()) {
                        case ORDER ->
                                ref(
                                        orderClient
                                                .create(
                                                        p.customerId(),
                                                        p.sku(),
                                                        p.productName(),
                                                        p.qty(),
                                                        key,
                                                        operator)
                                                .orderId());
                        case RECEIVE ->
                                ref(
                                        stockClient
                                                .receive(p.sku(), p.qty(), p.memo(), key, operator)
                                                .receiptId());
                        case RETRY -> ref(orderClient.retry(p.orderId(), key, operator).orderId());
                        case SHIP -> ref(orderClient.ship(p.orderId(), key, operator).orderId());
                        case CANCEL ->
                                ref(
                                        orderClient
                                                .cancel(p.orderId(), p.memo(), key, operator)
                                                .orderId());
                    };
            return ItemResult.done(item.itemNo(), ref);
        } catch (ServiceErrorException e) {
            // 서비스가 거절 (상태 위반, 없는 대상, 다른 작업이 처리 중 등): 사유를 그대로 카드에
            log.info(
                    "확인 작업 항목 거절 actionId={} item={} code={} message={}",
                    plan.actionId(),
                    item.itemNo(),
                    e.code(),
                    e.getMessage());
            return ItemResult.failed(item.itemNo(), e.code(), e.getMessage());
        } catch (Exception e) {
            // 연결 실패·타임아웃·5xx: 실제로는 처리됐을 수도 있음 → 같은 키로 재시도하면 안전 (07 7.4)
            log.warn(
                    "확인 작업 항목 실행 실패 actionId={} item={} type={}",
                    plan.actionId(),
                    item.itemNo(),
                    plan.actionType(),
                    e);
            return ItemResult.failed(
                    item.itemNo(), ErrorCode.DOWNSTREAM_FAILED.name(), downstreamMessage(plan));
        }
    }

    private static String ref(long id) {
        return String.valueOf(id);
    }

    private static String downstreamMessage(ExecutionPlan plan) {
        String service = plan.actionType() == ActionType.RECEIVE ? "재고" : "주문";
        return service + " 서비스 응답을 받지 못했습니다. 실패 항목 재시도로 다시 실행할 수 있습니다.";
    }
}
