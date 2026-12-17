# stock-service 패키지

> 재고 서비스의 모든 패키지와 파일입니다. 흐름과 규칙은 [재고 서비스 안내서](../services/stock.md)에 있습니다.
>
> 경로 기준: `stock-service/src/main/java/com/opstalk/stock/` · 파일 32개 · 담당 사람 2 (코드를 읽고 정리함, 담당자 확인 필요)

## 1. 한눈에

![stock-service 패키지](../../diagrams/stock-packages.png)

- 주문 이벤트는 `application/StockSagaListener` → `ReservationService` 로, 운영자 입고는 `api/StockController` → `StockCommandService` 로 들어옵니다.
- **재고 수량은 JPA 엔티티로 바꾸지 않습니다.** `domain/Stock` 은 조회 전용이고, 수량 변경은 `infra/StockQuantityUpdates` 의 조건부 `UPDATE … RETURNING` 한 문장으로만 합니다. 결과 수치는 `domain/StockNumbers` 로 돌아옵니다.
- 주문 서비스와 달리 `api`·`application` 에 하위 폴더가 없고, DTO 와 view 가 같은 폴더에 있습니다.

| 패키지 | 의존하는 곳 (`import`) |
|---|---|
| `api` | `application`, `domain`(`ProductResponse.from(Product)`), `common.idempotency`·`web` |
| `application` | `domain`, `infra`, `common.event`·`outbox`·`inbox`·`trace` |
| `domain` | `common.event`(`Snapshot`), `common.web`(예외 상위 클래스) |
| `infra` | `domain`, `application`(시드 실행기) |

## 2. `api/` — HTTP 입구

| 파일 | 종류 | 설명 |
|---|---|---|
| [`StockController`](../../../stock-service/src/main/java/com/opstalk/stock/api/StockController.java) | Controller | `GET /stocks?skus=`(여러 품목, 최대 100개), `GET /stocks/{sku}`, `POST /stocks/{sku}/receipts`(입고, `IdempotencyExecutor` 로 감쌈), `GET /stocks/{sku}/receipts`(입고 이력, 페이지) |
| [`ProductController`](../../../stock-service/src/main/java/com/opstalk/stock/api/ProductController.java) | Controller | `GET /products?q=`: 품목 검색. 에이전트가 "스캐너" 같은 말을 sku 로 바꿀 때 씀 |
| [`ReceiveStockRequest`](../../../stock-service/src/main/java/com/opstalk/stock/api/ReceiveStockRequest.java) | record | 입고 요청 본문 `quantity`(양수), `memo`(200자). `toCommand(sku)` |
| [`StockResponse`](../../../stock-service/src/main/java/com/opstalk/stock/api/StockResponse.java) | record | 재고 응답 (실재고·예약·가용) |
| [`ReceiptResponse`](../../../stock-service/src/main/java/com/opstalk/stock/api/ReceiptResponse.java) | record | 입고 응답. 멱등 재요청 때는 저장된 이 JSON 이 그대로 돌아감 |
| [`ReceiptHistoryResponse`](../../../stock-service/src/main/java/com/opstalk/stock/api/ReceiptHistoryResponse.java) | record | 입고 이력 한 줄 |
| [`ProductResponse`](../../../stock-service/src/main/java/com/opstalk/stock/api/ProductResponse.java) | record | 품목 `sku`, `name`. 엔티티를 받아 바로 바꿈 |

API 계약은 [06 4장](../../06-api-spec.md) 이 원본입니다.

## 3. `application/` — Saga 처리와 입고

| 파일 | 종류 | 설명 |
|---|---|---|
| [`StockSagaListener`](../../../stock-service/src/main/java/com/opstalk/stock/application/StockSagaListener.java) | Kafka 리스너 | `order-events` 구독(그룹 `stock-service`). `OrderCreated`·`OrderRetryRequested` → 예약, `OrderCancelled` → 해제, `OrderShipped` → 출고. 이벤트의 traceId 를 열어 결과 이벤트까지 같은 traceId |
| [`ReservationService`](../../../stock-service/src/main/java/com/opstalk/stock/application/ReservationService.java) | Service | 재고 쪽 Saga: `reserve`, `release`, `ship`. 모두 inbox 로 시작하고, 잠금 순서는 항상 예약 행(비관적 락) → 재고 행(조건부 UPDATE). 결과(`StockReserved`/`StockReserveFailed`/`StockReleased`/`StockShipped`)는 같은 트랜잭션에서 outbox. 취소가 예약보다 먼저 오면 방어행을 남김 |
| [`StockCommandService`](../../../stock-service/src/main/java/com/opstalk/stock/application/StockCommandService.java) | Service | 입고 `receive`: 수량 증가 → 입고 이력 → `StockReceived` outbox 를 한 트랜잭션에서. `seedIfEmpty` 는 시연용 초기 재고 |
| [`StockQueryService`](../../../stock-service/src/main/java/com/opstalk/stock/application/StockQueryService.java) | Service | 조회: `getStock`, `getStocks`, `getReceipts`(페이지), `searchProducts` |
| [`ReceiveCommand`](../../../stock-service/src/main/java/com/opstalk/stock/application/ReceiveCommand.java) | record | 입고 입력 |
| [`ReceiptResult`](../../../stock-service/src/main/java/com/opstalk/stock/application/ReceiptResult.java) | record | 입고 결과: 입고 번호와 변경 직후 재고 수치 |
| [`StockView`](../../../stock-service/src/main/java/com/opstalk/stock/application/StockView.java) | record | 재고 원본 조회 결과 |
| [`ReceiptView`](../../../stock-service/src/main/java/com/opstalk/stock/application/ReceiptView.java) | record | 입고 이력 한 줄 |

## 4. `domain/` — 재고·예약 엔티티

| 파일 | 종류 | 설명 |
|---|---|---|
| [`Stock`](../../../stock-service/src/main/java/com/opstalk/stock/domain/Stock.java) | Entity | 품목별 재고(품목당 1행). **조회 전용**. `version` 은 JPA `@Version` 이 아니라 변경마다 SQL 에서 +1 하는 값으로, 이벤트의 `stockVersion` 이 됨 |
| [`StockReservation`](../../../stock-service/src/main/java/com/opstalk/stock/domain/StockReservation.java) | Entity | 주문별 예약(주문당 1행, ID = orderId). 해제·출고 때 "얼마를 잡았는지" 기억. 전이(`release`, `ship`)는 이벤트로만 일어나 위반이면 예외 대신 `false`. 취소가 먼저 온 주문은 `RELEASED`·수량 0 방어행 |
| [`ReservationStatus`](../../../stock-service/src/main/java/com/opstalk/stock/domain/ReservationStatus.java) | enum | `RESERVED`·`RELEASED`·`SHIPPED`. 해제·출고는 `RESERVED` 일 때만 |
| [`StockReceipt`](../../../stock-service/src/main/java/com/opstalk/stock/domain/StockReceipt.java) | Entity | 입고 이력. 실재고가 왜 늘었는지의 근거 |
| [`Product`](../../../stock-service/src/main/java/com/opstalk/stock/domain/Product.java) | Entity | 품목 마스터. 시드(Flyway V2)로만 등록 |
| [`StockNumbers`](../../../stock-service/src/main/java/com/opstalk/stock/domain/StockNumbers.java) | record | 조건부 UPDATE 가 돌려준 변경 직후 수치. `toSnapshot()` 으로 이벤트의 `Snapshot` 이 됨 |
| [`ProductNotFoundException`](../../../stock-service/src/main/java/com/opstalk/stock/domain/ProductNotFoundException.java) | Exception | 404 `PRODUCT_NOT_FOUND` |

예약 상태 전이 표는 [03 2장](../../03-domain-state.md) 이 원본입니다.

## 5. `infra/` — 수량 변경 SQL, 잠금, 저장소

| 파일 | 종류 | 설명 |
|---|---|---|
| [`StockQuantityUpdates`](../../../stock-service/src/main/java/com/opstalk/stock/infra/StockQuantityUpdates.java) | interface | 수량 변경 4종 `reserveIfAvailable`, `release`, `ship`, `receive`. 모두 UPDATE 한 문장으로 판단·변경하고 `version + 1`, 직후 수치를 `RETURNING` 으로 받음. 조건이 안 맞으면 빈 값 |
| [`StockQuantityUpdatesImpl`](../../../stock-service/src/main/java/com/opstalk/stock/infra/StockQuantityUpdatesImpl.java) | class | 위 구현. `JdbcTemplate` 으로 실행(JPA `@Modifying` + `RETURNING` 이 버전마다 달라서). 서비스 트랜잭션에 그대로 참여 |
| [`StockRepository`](../../../stock-service/src/main/java/com/opstalk/stock/infra/StockRepository.java) | interface (JPA) | 재고 조회 + `StockQuantityUpdates` |
| [`StockReservationRepository`](../../../stock-service/src/main/java/com/opstalk/stock/infra/StockReservationRepository.java) | interface (JPA) | `findByIdForUpdate(orderId)`: 예약 행 비관적 락 |
| [`LockTimeouts`](../../../stock-service/src/main/java/com/opstalk/stock/infra/LockTimeouts.java) | Component | `limit()`: 현재 트랜잭션에 `SET LOCAL lock_timeout` 3초. 넘으면 예외 → 리스너 재시도 |
| [`StockReceiptRepository`](../../../stock-service/src/main/java/com/opstalk/stock/infra/StockReceiptRepository.java) | interface (JPA) | 품목별 입고 이력, 최신순 페이지 |
| [`ProductRepository`](../../../stock-service/src/main/java/com/opstalk/stock/infra/ProductRepository.java) | interface (JPA) | `search(q)`: sku·이름 대소문자 무시 부분 일치 |
| [`StockSeedRunner`](../../../stock-service/src/main/java/com/opstalk/stock/infra/StockSeedRunner.java) | Component | 시연용 초기 재고. SQL 로 바로 넣으면 이벤트가 없어 readModel 이 비므로 입고 로직(`seedIfEmpty`)으로 넣음. 입고 이력이 비었을 때만. 테스트에서는 `stock.seed.enabled=false` |

## 6. `config/` 와 진입점

| 파일 | 종류 | 설명 |
|---|---|---|
| [`ClockConfig`](../../../stock-service/src/main/java/com/opstalk/stock/config/ClockConfig.java) | Config | 주입받는 `Clock` (테스트에서 고정 시각) |
| [`StockServiceApplication`](../../../stock-service/src/main/java/com/opstalk/stock/StockServiceApplication.java) | class | Spring Boot 진입점 |

## 더 보기

[재고 서비스 안내서](../services/stock.md) · [패키지 안내서](README.md) · [07 4장 조건부 UPDATE](../../07-concurrency-idempotency.md) · [03 2장 예약 상태](../../03-domain-state.md)
