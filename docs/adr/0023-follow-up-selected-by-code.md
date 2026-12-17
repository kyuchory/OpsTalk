# ADR-0023. 후속 제안: 재처리 주문은 코드가 고르고 LLM 은 문장만

| 상태 | 날짜 | 분류 | 출처 |
|---|---|---|---|
| 채택 | 2026-12-15 | AI | 08 7.3.1, 변경 이력 v0.11.1 |

## 맥락

입고를 확인하면 보류 주문 재처리 카드를 바로 내야 합니다. LLM 이 `propose_retry` 로 주문 번호·수량을 고르면 틀릴 수 있고, 도구 호출 반복만큼 확인 응답이 늦어집니다.

## 결정

- `FollowUpProposer` 가 readModel 순서(우선 거래처 → 접수 순)대로, **재고 서비스의 지금 가용 재고** 안에서 전량을 채울 수 있는 주문만 고릅니다.
- 정책 검색 1건을 카드 근거로 붙이고(3초 제한), LLM 은 도구 없이 안내 문장만 씁니다(5초 제한, 실패하면 정해 둔 문장).
- 후속 제안에서 무슨 일이 나도 입고 확인 자체는 실패하지 않습니다(새 트랜잭션으로 저장).

## 검토한 대안

- LLM 이 도구로 직접 고름: 정책 순서·수량이 틀릴 수 있고 느림 (08 7.3.1)

## 결과와 대가

- 좋은 점: 정책대로 고른 결과가 매번 같음(시연·E2E 로 확인), 확인 응답이 빠름
- 대가: 고르는 규칙을 바꾸려면 코드를 고쳐야 함(정책 문서만 고쳐서는 안 바뀜)

## 더 볼 곳

- [`FollowUpProposer.java`](../../agent-service/src/main/java/com/opstalk/agent/action/FollowUpProposer.java)
- [`FollowUpWriter.java`](../../agent-service/src/main/java/com/opstalk/agent/action/FollowUpWriter.java)
