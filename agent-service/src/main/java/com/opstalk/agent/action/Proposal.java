package com.opstalk.agent.action;

import com.opstalk.agent.client.CustomerView;
import java.util.List;

/** 제안 결과. 카드를 만들었거나({@link Proposed}), 만들지 않은 이유({@link NotProposed}) */
public sealed interface Proposal {

    /** 카드에서 뺀 대상과 이유. 예: ("주문 1024", "현재 상태가 출고 완료라 재처리할 수 없음") */
    record Excluded(String target, String reason) {}

    /** PROPOSED 로 저장된 카드. 일부 대상이 빠졌으면 excluded 에 */
    record Proposed(PendingAction action, List<Excluded> excluded) implements Proposal {}

    /**
     * 카드를 만들지 않음. LLM 이 이유를 사용자에게 설명하거나 되묻게 합니다.
     *
     * @param candidates 거래처 이름이 여러 거래처에 맞을 때 후보 (아니면 빈 목록)
     */
    record NotProposed(String reason, List<Excluded> excluded, List<CustomerView> candidates)
            implements Proposal {

        static NotProposed of(String reason) {
            return new NotProposed(reason, List.of(), List.of());
        }

        static NotProposed of(String reason, List<Excluded> excluded) {
            return new NotProposed(reason, excluded, List.of());
        }
    }
}
