# ADR-0021. 초기 재고는 SQL 시드가 아니라 입고 로직으로

| 상태 | 날짜 | 분류 | 출처 |
|---|---|---|---|
| 채택 | 2026-12-04 | 구현 | 09 6장, 변경 이력 v0.7.0·v0.7.2 |

## 맥락

SQL 시드로 재고 수량을 넣으면 이벤트가 나가지 않아 readModel 에 재고가 생기지 않습니다.

## 결정

- Flyway 시드는 품목과 `on_hand = 0` 만 만듭니다. 초기 수량은 `StockSeedRunner` 가 **재고 서비스의 입고 로직**으로 넣어 StockReceived 가 발행되게 합니다.
- `stock_receipt` 가 비어 있을 때만 실행합니다. 시연 초기화 스크립트도 이 동작을 이용합니다.

## 검토한 대안

- SQL 시드로 수량 입력: readModel 이 비어 있게 됨

## 결과와 대가

- 좋은 점: 초기 상태도 다른 입고와 같은 경로라 readModel 이 늘 맞음
- 대가: 재고 서비스가 처음 뜰 때 입고 이벤트가 나감(테스트에서는 `stock.seed.enabled: false`)

## 더 볼 곳

- [`StockSeedRunner.java`](../../stock-service/src/main/java/com/opstalk/stock/infra/StockSeedRunner.java)
- [09 6장](../09-readmodel.md)
