# ADR-0014. 모든 쓰기 API 에 Idempotency-Key

| 상태 | 날짜 | 분류 | 출처 |
|---|---|---|---|
| 채택 | 2026-12-03 | 신뢰성 | 00 D19, 07 7장, 변경 이력 v0.2.0·v0.6.1 |

## 맥락

타임아웃 후 재시도, 버튼 연타, 카드 실행 재시도에서 같은 쓰기가 두 번 일어나면 주문·입고가 중복됩니다.

## 결정

- 모든 쓰기 API 는 `Idempotency-Key` 헤더가 필수이고, 서비스마다 `idempotency_record` 테이블에 결과를 저장해 같은 키는 같은 응답을 돌려줍니다.
- 같은 키 판단에는 메서드·경로도 포함합니다. 첫 요청이 아직 처리 중이면 최대 10초 기다린 뒤 409.

## 검토한 대안

- `orders.idempotency_key` 컬럼: 주문 등록에만 통해 서비스별 테이블로 일원화 (v0.2.0)

## 결과와 대가

- 좋은 점: 화면·에이전트·시뮬레이터 모두 안전하게 재시도
- 대가: 호출하는 쪽이 키를 만들고 보관해야 함(카드 항목은 `actionId:itemNo`)

## 더 볼 곳

- [`IdempotencyExecutor.java`](../../common/src/main/java/com/opstalk/common/idempotency/IdempotencyExecutor.java)
- [07 7장](../07-concurrency-idempotency.md)
