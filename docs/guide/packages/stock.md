# stock-service 패키지

> 재고 서비스의 패키지 5개와 파일 32개가 각각 무슨 일을 하는지 정리한 문서이다. 파일을 열었을 때 찾아보는 사전 역할을 하며, 흐름과 규칙은 [재고 서비스 안내서](../services/stock.md)가 맡는다.
>
> 경로 기준: `stock-service/src/main/java/com/opstalk/stock/` · 파일 32개 · 담당 사람 2 (코드를 읽고 정리했으며, 담당자 확인이 필요하다)

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 재고 수량은 어디서 바뀌는가? | `infra/StockQuantityUpdates` 의 조건부 `UPDATE … RETURNING` 한 문장에서만 바뀐다 | 4장 |
| 주문 이벤트는 어디로 들어오는가? | `StockSagaListener` 가 받아 `ReservationService` 의 `reserve`·`release`·`ship` 으로 넘긴다 | 2.1 |
| 취소가 예약보다 먼저 오면 어떻게 되는가? | `RELEASED`·수량 0 인 방어행을 남긴다 | 2.1, 3.1 |
| 잠금을 오래 기다리면 어떻게 되는가? | 3초가 넘으면 예외가 나고 리스너가 다시 시도한다 | 4장 |

### 핵심 규칙

**1. 재고 수량은 JPA 엔티티로 바꾸지 않는다.**

`domain/Stock` 은 조회 전용이다. 수량 변경은 조건 검사와 변경을 SQL 한 문장으로 하고, 결과 수치는 `domain/StockNumbers` 로 돌아온다. 엔티티로 읽고 고쳐 쓰면 동시에 들어온 두 예약이 같은 가용 수량을 보고 둘 다 성공할 수 있다. <!-- 확인 필요: 추론으로 추가 -->

**2. 잠금 순서는 항상 예약 행 → 재고 행이다.**

예약 행은 비관적 락으로, 재고 행은 조건부 UPDATE 로 잡는다. 순서가 섞이면 두 트랜잭션이 서로를 기다리는 교착 상태가 생길 수 있다. <!-- 확인 필요: 추론으로 추가 -->

**3. 결과 이벤트는 수량 변경과 같은 트랜잭션에서 outbox 로 남긴다.**

변경 직후 수치(`Snapshot`)와 `stockVersion` 을 함께 실어, 받는 쪽이 순서가 바뀐 이벤트를 거를 수 있게 한다.

### 전체 그림

![stock-service 패키지](../../diagrams/stock-packages.png)

입구는 세 가지이다.

```
[주문 이벤트]  order-events ─▶ StockSagaListener ─▶ ReservationService ─▶ StockQuantityUpdates
[운영자 입고]  api/StockController ─▶ IdempotencyExecutor ─▶ StockCommandService ─▶ StockQuantityUpdates
[시연 시드]    StockSeedRunner (시작 시) ─▶ StockCommandService.seedIfEmpty
```

| 패키지 | 하는 일 | 하지 않는 일 | 의존하는 곳 (`import`) |
|---|---|---|---|
| `api` | HTTP 요청을 받아 `application` 을 부른다 | 트랜잭션 | `application`, `domain`(`ProductResponse.from(Product)`), `common.idempotency`·`web` |
| `application` | 트랜잭션을 열고 inbox·잠금·수량 변경·outbox 를 묶는다 | SQL 작성 | `domain`, `infra`, `common.event`·`outbox`·`inbox`·`trace` |
| `domain` | 엔티티, 예약 전이 규칙 | 재고 수량 변경 | `common.event`(`Snapshot`), `common.web`(예외 상위 클래스) |
| `infra` | 수량 변경 SQL, 잠금, 저장소, 시드 | 업무 판단 | `domain`, `application`(시드 실행기) |
| `config` | `Clock` | — | — |

> 주문 서비스와 달리 `api`·`application` 에 하위 폴더가 없고, DTO 와 view 가 같은 폴더에 있다. 그림의 점선 "시드"(`infra` → `application`)는 의도된 역방향이다 ([패키지 안내서 2.1](README.md#21-규칙과-다른-방향-세-가지)).

## 1. `api/` — HTTP 입구

파일 7개이다. Controller 2개와 요청·응답 record 5개로 나뉜다.

| 파일 | 경로 | 하는 일 |
|---|---|---|
| [`StockController`](../../../stock-service/src/main/java/com/opstalk/stock/api/StockController.java) | `GET /stocks?skus=` | 여러 품목 조회 (최대 100개) |
| | `GET /stocks/{sku}` | 한 품목 조회 |
| | `POST /stocks/{sku}/receipts` | 입고. `IdempotencyExecutor` 로 감싼다 |
| | `GET /stocks/{sku}/receipts` | 입고 이력 (페이지) |
| [`ProductController`](../../../stock-service/src/main/java/com/opstalk/stock/api/ProductController.java) | `GET /products?q=` | 품목 검색. 에이전트가 "스캐너" 같은 말을 sku 로 바꿀 때 쓴다 |

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`ReceiveStockRequest`](../../../stock-service/src/main/java/com/opstalk/stock/api/ReceiveStockRequest.java) | record | 입고 요청 본문 `quantity`(양수), `memo`(200자). `toCommand(sku)` 로 입력을 만든다 |
| [`StockResponse`](../../../stock-service/src/main/java/com/opstalk/stock/api/StockResponse.java) | record | 재고 응답 (실재고·예약·가용) |
| [`ReceiptResponse`](../../../stock-service/src/main/java/com/opstalk/stock/api/ReceiptResponse.java) | record | 입고 응답. 멱등 재요청 때는 저장된 이 JSON 이 그대로 돌아간다 |
| [`ReceiptHistoryResponse`](../../../stock-service/src/main/java/com/opstalk/stock/api/ReceiptHistoryResponse.java) | record | 입고 이력 한 줄 |
| [`ProductResponse`](../../../stock-service/src/main/java/com/opstalk/stock/api/ProductResponse.java) | record | 품목 `sku`, `name`. 엔티티를 받아 바로 바꾼다 |

> API 계약의 원본은 [06 4장](../../06-api-spec.md)이다.

## 2. `application/` — Saga 처리와 입고

파일 8개이다. 상태를 바꾸는 파일 3개와 조회·입출력 파일 5개로 나뉜다.

### 2.1 상태를 바꾸는 파일

| 파일 | 종류 | 하는 일 | 남기는 이벤트 (outbox) |
|---|---|---|---|
| [`StockSagaListener`](../../../stock-service/src/main/java/com/opstalk/stock/application/StockSagaListener.java) | Kafka 리스너 | `order-events` 를 구독하고 (그룹 `stock-service`) 이벤트별로 나눠 넘긴다 (아래 표) | — |
| [`ReservationService`](../../../stock-service/src/main/java/com/opstalk/stock/application/ReservationService.java) | Service | 재고 쪽 Saga `reserve`, `release`, `ship`. 모두 inbox 로 시작한다 | `StockReserved`, `StockReserveFailed`, `StockReleased`, `StockShipped` |
| [`StockCommandService`](../../../stock-service/src/main/java/com/opstalk/stock/application/StockCommandService.java) | Service | 입고 `receive`: 수량 증가 → 입고 이력 → outbox 를 한 트랜잭션에서 한다. `seedIfEmpty` 는 시연용 초기 재고이다 | `StockReceived` |

| 받는 이벤트 | 부르는 메서드 |
|---|---|
| `OrderCreated`, `OrderRetryRequested` | `reserve` (예약) |
| `OrderCancelled` | `release` (해제) |
| `OrderShipped` | `ship` (출고) |

**리스너는 이벤트의 traceId 를 열어, 결과 이벤트까지 같은 traceId 로 이어 간다.**

**취소가 예약보다 먼저 오면 방어행을 남긴다.** 그래서 나중에 도착한 예약 이벤트가 이미 취소된 주문의 재고를 잡지 않는다. <!-- 확인 필요: 추론으로 추가 -->

### 2.2 조회와 입출력 파일

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`StockQueryService`](../../../stock-service/src/main/java/com/opstalk/stock/application/StockQueryService.java) | Service | 조회 `getStock`, `getStocks`, `getReceipts`(페이지), `searchProducts` |
| [`ReceiveCommand`](../../../stock-service/src/main/java/com/opstalk/stock/application/ReceiveCommand.java) | record | 입고 입력 |
| [`ReceiptResult`](../../../stock-service/src/main/java/com/opstalk/stock/application/ReceiptResult.java) | record | 입고 결과. 입고 번호와 변경 직후 재고 수치 |
| [`StockView`](../../../stock-service/src/main/java/com/opstalk/stock/application/StockView.java) | record | 재고 원본 조회 결과 |
| [`ReceiptView`](../../../stock-service/src/main/java/com/opstalk/stock/application/ReceiptView.java) | record | 입고 이력 한 줄 |

## 3. `domain/` — 재고·예약 엔티티

파일 7개이다. 엔티티 4개, enum 1개, record 1개, 예외 1개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`Stock`](../../../stock-service/src/main/java/com/opstalk/stock/domain/Stock.java) | Entity | 품목별 재고 (품목당 1행). **조회 전용**이다 |
| [`StockReservation`](../../../stock-service/src/main/java/com/opstalk/stock/domain/StockReservation.java) | Entity | 주문별 예약 (주문당 1행, ID = orderId). 해제·출고 때 "얼마를 잡았는지" 기억한다 |
| [`ReservationStatus`](../../../stock-service/src/main/java/com/opstalk/stock/domain/ReservationStatus.java) | enum | `RESERVED`·`RELEASED`·`SHIPPED` |
| [`StockReceipt`](../../../stock-service/src/main/java/com/opstalk/stock/domain/StockReceipt.java) | Entity | 입고 이력. 실재고가 왜 늘었는지의 근거이다 |
| [`Product`](../../../stock-service/src/main/java/com/opstalk/stock/domain/Product.java) | Entity | 품목 마스터. 시드(Flyway V2)로만 등록한다 |
| [`StockNumbers`](../../../stock-service/src/main/java/com/opstalk/stock/domain/StockNumbers.java) | record | 조건부 UPDATE 가 돌려준 변경 직후 수치. `toSnapshot()` 으로 이벤트의 `Snapshot` 이 된다 |
| [`ProductNotFoundException`](../../../stock-service/src/main/java/com/opstalk/stock/domain/ProductNotFoundException.java) | Exception | 404 `PRODUCT_NOT_FOUND` |

**`Stock` 의 `version` 은 JPA `@Version` 이 아니다.** 변경마다 SQL 에서 +1 하는 값이고, 이벤트의 `stockVersion` 이 된다.

### 3.1 `StockReservation` 의 전이

예약 전이는 이벤트로만 일어나서, 허용되지 않으면 예외 대신 `false` 를 돌려준다.

| 메서드 | 허용 상태 | 결과 상태 | 허용되지 않을 때 |
|---|---|---|---|
| `release` | `RESERVED` | `RELEASED` | `false` |
| `ship` | `RESERVED` | `SHIPPED` | `false` |

위 표에 없는 전이는 모두 거절한다. 취소가 먼저 온 주문의 예약 행은 처음부터 `RELEASED`·수량 0 인 방어행으로 만든다.

> 예약 상태 전이 표의 원본은 [03 2장](../../03-domain-state.md)이다.

## 4. `infra/` — 수량 변경 SQL, 잠금, 저장소

파일 8개이다. 수량 변경 2개, 잠금 1개, 저장소 4개, 시드 1개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`StockQuantityUpdates`](../../../stock-service/src/main/java/com/opstalk/stock/infra/StockQuantityUpdates.java) | interface | 수량 변경 4종 `reserveIfAvailable`, `release`, `ship`, `receive` |
| [`StockQuantityUpdatesImpl`](../../../stock-service/src/main/java/com/opstalk/stock/infra/StockQuantityUpdatesImpl.java) | class | 위 구현. `JdbcTemplate` 으로 실행하고 서비스 트랜잭션에 그대로 참여한다 |
| [`LockTimeouts`](../../../stock-service/src/main/java/com/opstalk/stock/infra/LockTimeouts.java) | Component | `limit()`: 현재 트랜잭션에 `SET LOCAL lock_timeout` 3초를 건다 |
| [`StockRepository`](../../../stock-service/src/main/java/com/opstalk/stock/infra/StockRepository.java) | interface (JPA) | 재고 조회. `StockQuantityUpdates` 를 함께 상속한다 |
| [`StockReservationRepository`](../../../stock-service/src/main/java/com/opstalk/stock/infra/StockReservationRepository.java) | interface (JPA) | `findByIdForUpdate(orderId)`: 예약 행 비관적 락 |
| [`StockReceiptRepository`](../../../stock-service/src/main/java/com/opstalk/stock/infra/StockReceiptRepository.java) | interface (JPA) | 품목별 입고 이력, 최신순 페이지 |
| [`ProductRepository`](../../../stock-service/src/main/java/com/opstalk/stock/infra/ProductRepository.java) | interface (JPA) | `search(q)`: sku·이름을 대소문자 무시 부분 일치로 찾는다 |
| [`StockSeedRunner`](../../../stock-service/src/main/java/com/opstalk/stock/infra/StockSeedRunner.java) | Component | 시연용 초기 재고. 입고 이력이 비었을 때만 넣는다. 테스트에서는 `stock.seed.enabled=false` |

**수량 변경 4종은 모두 UPDATE 한 문장으로 판단하고 바꾼다.** 같은 문장에서 `version + 1` 을 하고, 직후 수치를 `RETURNING` 으로 받는다. 조건이 맞지 않으면 빈 값을 돌려준다.

**JPA `@Modifying` 이 아니라 `JdbcTemplate` 을 쓴다.** `@Modifying` 과 `RETURNING` 의 조합은 버전마다 동작이 달라서이다.

**잠금 대기가 3초를 넘으면 예외가 나고 리스너가 다시 시도한다.**

**시드는 SQL 이 아니라 입고 로직(`seedIfEmpty`)으로 넣는다.** SQL 로 바로 넣으면 이벤트가 나가지 않아 readModel 이 빈다.

> 조건부 UPDATE 의 원본은 [07 4장](../../07-concurrency-idempotency.md)이다.

## 5. `config/` 와 진입점

파일 2개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`ClockConfig`](../../../stock-service/src/main/java/com/opstalk/stock/config/ClockConfig.java) | Config | 주입받는 `Clock`. 테스트에서 시각을 고정한다 |
| [`StockServiceApplication`](../../../stock-service/src/main/java/com/opstalk/stock/StockServiceApplication.java) | class | Spring Boot 진입점 |

## 더 보기

[재고 서비스 안내서](../services/stock.md) · [패키지 안내서](README.md) · [07 4장 조건부 UPDATE](../../07-concurrency-idempotency.md) · [03 2장 예약 상태](../../03-domain-state.md)
