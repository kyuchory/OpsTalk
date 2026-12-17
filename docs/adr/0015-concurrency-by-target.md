# ADR-0015. 동시성 기법은 대상마다 다르게

| 상태 | 날짜 | 분류 | 출처 |
|---|---|---|---|
| 채택 | 2026-12-03 | 신뢰성 | 00 D20, 07 1~5장, 변경 이력 v0.8.1·v0.9.0 |

## 맥락

같은 주문에 출고·취소·확정이 동시에 오고, 같은 품목 재고를 여러 주문이 동시에 잡으며, 확인 카드를 두 번 누를 수 있습니다. 상황마다 경합 모양이 다릅니다.

## 결정

- **주문 상태 전이**: 비관적 락(`SELECT ... FOR UPDATE`). 잠금 대기는 3초(`SET LOCAL lock_timeout`), 넘으면 409 `ORDER_BUSY`.
- **재고 수량**: 조건부 원자 UPDATE(`UPDATE ... WHERE 가용 >= 요청 RETURNING`). 판단 조건이 하나라 한 문장으로 끝남.
- **확인 카드**: 낙관적 락(`@Version`).

## 검토한 대안

- 재고에도 SELECT FOR UPDATE: 몰리는 행에서 잠금 시간이 김 (07 "왜 락 대신 조건부 UPDATE인가")
- 잠금 대기를 `@QueryHints` 로: Hibernate 6.6 PostgreSQL 방언이 무시해 한도 없이 기다림 (v0.8.1)

## 결과와 대가

- 좋은 점: 경합이 심한 재고는 가장 짧은 잠금, 상태 규칙이 복잡한 주문은 단순한 순차 처리
- 대가: 기법이 셋이라 07 11장 PR 체크리스트로 확인

## 더 볼 곳

- [`OrderLockingImpl.java`](../../order-service/src/main/java/com/opstalk/order/infra/OrderLockingImpl.java)
- [`StockQuantityUpdatesImpl.java`](../../stock-service/src/main/java/com/opstalk/stock/infra/StockQuantityUpdatesImpl.java)
- [`PendingAction.java`](../../agent-service/src/main/java/com/opstalk/agent/action/PendingAction.java)
- [07](../07-concurrency-idempotency.md)
