package com.opstalk.agent.action;

import java.util.List;
import java.util.UUID;

/**
 * 선점(1단계)에서 꺼낸 실행 계획. 2단계는 DB 없이 이 값만으로 서비스를 호출합니다 (docs/07 5장).
 *
 * @param operatorId 실행을 확인한 운영자. 서비스에 {@code X-Operator-Id} 로 넘겨 등록자·입고자로 기록됨
 */
public record ExecutionPlan(
        UUID actionId, ActionType actionType, long operatorId, List<ItemRun> items) {

    /** 멱등성 키 {@code actionId:itemNo}. 재시도·복구에서도 같은 키라 서비스가 두 번 처리하지 않음 (07 7.4) */
    public String keyOf(ItemRun item) {
        return actionId + ":" + item.itemNo();
    }
}
