# 주문 서비스 (order-service)

> 주문의 **원본 상태를 가진 유일한 서비스**입니다. 주문을 받고, 재고 서비스의 예약 결과 이벤트로 확정·보류를 정하고, 운영자 요청으로 출고·취소·재처리를 합니다.
>
> 포트 8081 · 스키마 `order_svc` · 담당 이민준 · 기준 2026-12-17 develop

## 1. 한눈에

| 하는 일 | 하지 않는 일 |
|---|---|
| 주문 등록(PENDING), 출고·취소·재처리 API | 재고 수량 계산·예약 (재고 서비스가 함) |
| `stock-events` 의 예약 결과로 확정(CONFIRMED)·보류(STOCK_SHORT) | 알림 문구 만들기 (알림 서비스) |
| 10분 넘게 결과가 없는 주문을 시간 초과(TIMEOUT)로 정리 | 목록 화면용 조회 (readModel 이 함, [readmodel.md](readmodel.md)) |
| 상태가 바뀔 때마다 `order-events` 로 이벤트 발행 | 어느 주문을 먼저 재처리할지 고르기 (에이전트) |

**한 줄 원칙:** 상태는 `Order` 엔티티의 메서드로만 바뀌고, 바뀌면 **같은 트랜잭션에서** outbox 에 이벤트를 남깁니다 ([ADR-0004](../../adr/0004-transactional-outbox.md)).

## 2. 코드 지도

> 모든 패키지와 파일의 설명, 패키지 그림: [패키지 안내서 · order](../packages/order.md)

경로 기준: `order-service/src/main/java/com/opstalk/order/`

| 패키지 | 파일 | 읽는 순서와 요점 |
|---|---|---|
| `domain` | [Order.java](../../../order-service/src/main/java/com/opstalk/order/domain/Order.java) | **①** 상태 전이 규칙 전부. API 요청이 허용되지 않으면 예외(409), 이벤트·스케줄러가 부른 전이가 늦게 오면 `false` |
| `application` | [OrderCommandService.java](../../../order-service/src/main/java/com/opstalk/order/application/OrderCommandService.java) | **②** 등록·출고·취소·재처리. 잠금 → 엔티티 메서드 → outbox |
| `application` | [OrderSagaService.java](../../../order-service/src/main/java/com/opstalk/order/application/OrderSagaService.java) | **③** 예약 결과 수신. inbox → 잠금 → 확정/보류 → outbox |
| `application` | [OrderSagaListener.java](../../../order-service/src/main/java/com/opstalk/order/application/OrderSagaListener.java) | `stock-events` 구독. 이벤트 종류만 보고 ③ 으로 넘김 |
| `application` | [OrderTimeoutService.java](../../../order-service/src/main/java/com/opstalk/order/application/OrderTimeoutService.java) | 시간 초과 한 건 처리 (건마다 트랜잭션) |
| `infra` | [OrderTimeoutScheduler.java](../../../order-service/src/main/java/com/opstalk/order/infra/OrderTimeoutScheduler.java) | 1분마다 후보를 찾아 한 건씩 호출 |
| `infra` | [OrderLockingImpl.java](../../../order-service/src/main/java/com/opstalk/order/infra/OrderLockingImpl.java) | `SELECT … FOR UPDATE` + `lock_timeout` 3초 |
| `api` | [OrderController.java](../../../order-service/src/main/java/com/opstalk/order/api/OrderController.java) | 쓰기 API 는 모두 `IdempotencyExecutor` 로 감쌈 |
| `api` | `CustomerController.java` | 거래처 조회 (이름 부분 일치, ID) |

공통 모듈에서 가져다 쓰는 것: `OutboxAppender`·`OutboxRelay`(발행), `InboxGuard`(중복 수신), `IdempotencyExecutor`(멱등 키), `OperatorContext`(Gateway 가 넣은 운영자 ID). 위치는 `common/src/main/java/com/opstalk/common/` 아래입니다.

## 3. 주문 상태

![주문 상태와 전이](../../diagrams/order-state.png)

| 상태 | 뜻 | 여기서 나가는 길 |
|---|---|---|
| PENDING 대기 | 재고 예약 결과를 기다림 | 예약 성공 → 확정, 예약 실패 → 보류, 10분 초과 → 시간 초과, 취소 |
| CONFIRMED 확정 | 재고가 잡힘 | 출고, 취소(재고 측이 예약을 풂) |
| STOCK_SHORT 보류 | 재고 부족 또는 없는 품목 (`shortReason`) | **재처리** → 다시 대기, 취소 |
| SHIPPED · CANCELLED · TIMEOUT | 끝 상태 | 없음 |

- **API 가 부르는 전이**(출고·취소·재처리)는 허용되지 않으면 `InvalidStateTransitionException` → 409 `INVALID_ORDER_STATE`.
- **이벤트·스케줄러가 부르는 전이**(확정·보류·시간 초과)는 PENDING 이 아니면 `false` 를 돌려주고 아무것도 하지 않습니다. 취소한 뒤에 예약 결과가 늦게 오는 일은 정상이라, 예외를 던지면 같은 메시지를 계속 다시 받게 되기 때문입니다.
- 재처리하면 `retryCount` 가 1 늘고 `pendingSince` 가 지금으로 바뀌어 **10분을 다시 셉니다.**
- 거래처 이름·품명은 주문할 때 값을 복사해 둡니다(스냅샷). 나중에 거래처 정보가 바뀌어도 주문 기록은 그대로입니다.

더 보기: [03 1장](../../03-domain-state.md) (전이 표 원본), [ADR-0008](../../adr/0008-stock-short-hold-and-ai-retry.md), [ADR-0009](../../adr/0009-cancel-before-shipping.md)

## 4. 등록에서 확정까지

![주문 등록에서 확정까지](../../diagrams/order-sequence.png)

| 단계 | 코드 | 한 트랜잭션에서 일어나는 일 |
|---|---|---|
| 01–04 | `OrderController.create` → `IdempotencyExecutor.execute` → `OrderCommandService.create` | 멱등 키 기록, `orders` INSERT(PENDING), `outbox` INSERT(OrderCreated). 응답 202 |
| 05 | `OutboxRelay` (공통, 0.5초 주기) | outbox 의 미발행 행을 `order-events` 로 보냄. 키 = orderId |
| — | 재고 서비스 | 예약을 시도하고 `StockReserved` 또는 `StockReserveFailed` 발행 |
| 06–09 | `OrderSagaListener.listen` → `OrderSagaService.onStockReserved` | `processed_events` 기록 → 주문 잠금 → `confirm()` → outbox(OrderConfirmed) |
| 10 | `OutboxRelay` | `OrderConfirmed` 발행 → 알림·readModel 이 받음 |

예약 실패면 09 에서 `markStockShort()` 와 `OrderStockShort` 가 대신 나갑니다. 둘 다 같은 구조입니다.

**왜 잠그는가:** 예약 결과를 반영하는 순간 운영자가 같은 주문을 취소할 수 있습니다. 두 쪽이 모두 `findByIdForUpdate` 로 잠그므로 하나가 끝난 뒤 다른 쪽이 최신 상태를 봅니다. 3초 안에 잠금을 못 얻으면 API 는 409 `ORDER_BUSY` 를 돌려주고, 같은 멱등 키로 다시 보내면 처리됩니다 ([07 3장](../../07-concurrency-idempotency.md), [ADR-0015](../../adr/0015-concurrency-by-target.md)).

## 5. 주고받는 것

### API (Gateway 경유 `/api/orders/**`, 시뮬레이터는 직접)

| 메서드 | 경로 | 성공 | 전이 · 발행 이벤트 |
|---|---|---|---|
| POST 🔑 | `/orders` | 202 | → PENDING · `OrderCreated` |
| POST 🔑 | `/orders/{id}/ship` | 200 | CONFIRMED → SHIPPED · `OrderShipped` |
| POST 🔑 | `/orders/{id}/cancel` | 200 | 출고 전 → CANCELLED · `OrderCancelled(OPERATOR)` |
| POST 🔑 | `/orders/{id}/retry` | 202 | STOCK_SHORT → PENDING · `OrderRetryRequested` |
| GET | `/orders/{id}`, `/orders?ids=&status=&sku=&customerId=` | 200 | 원본 조회 (에이전트가 카드를 만들 때 원본 상태 확인에 씀) |
| GET | `/customers?name=`, `/customers/{id}` | 200 | 거래처 조회 |

🔑 = `Idempotency-Key` 헤더 필수 ([ADR-0014](../../adr/0014-idempotency-key-everywhere.md)). 수동 등록(`channel=MANUAL`)은 운영자 헤더가 없으면 401, 시뮬레이터 주문(`EXTERNAL`)은 등록자가 null 입니다. 전체 명세: [06 3장](../../06-api-spec.md)

### 이벤트

| 방향 | 토픽 | 이벤트 | 누가 받나 |
|---|---|---|---|
| 발행 | `order-events` | OrderCreated, OrderConfirmed, OrderStockShort, OrderRetryRequested, OrderShipped, OrderCancelled | 재고(Created·RetryRequested·Shipped·Cancelled), 알림, readModel |
| 구독 | `stock-events` | StockReserved, StockReserveFailed | 나머지(StockReceived 등)는 그냥 넘김 |

`OrderCancelled` 의 `reason` 은 운영자 취소면 `OPERATOR`, 시간 초과면 `TIMEOUT` 입니다. readModel 과 알림이 이 값으로 두 경우를 구분하므로 바꾸면 안 됩니다. 필드 정의: [04](../../04-event-contract.md)

## 6. 지켜야 할 규칙

| 규칙 | 이유 | 어디서 지키나 |
|---|---|---|
| 상태 변경과 이벤트 기록은 한 트랜잭션 | DB 는 바뀌었는데 이벤트가 안 나가는 일 방지 | `OutboxAppender.append` 를 `@Transactional` 안에서 호출 ([ADR-0004](../../adr/0004-transactional-outbox.md)) |
| 같은 이벤트는 한 번만 처리 | Kafka 는 같은 메시지를 다시 줄 수 있음 | `InboxGuard.tryMarkProcessed` 를 맨 앞에 ([ADR-0005](../../adr/0005-inbox-dedup.md)) |
| 상태를 바꾸기 전에 잠금 | API 와 이벤트가 같은 주문을 동시에 건드림 | `OrderLocking.findByIdForUpdate` |
| 시간 초과는 건마다 트랜잭션 | 여러 주문을 한 번에 잠그면 교착 위험 | `OrderTimeoutScheduler` 가 한 건씩 호출 |
| 주문 1건 = 품목 1개 | Saga 와 재처리 단위를 단순하게 | `Order.create` ([ADR-0007](../../adr/0007-one-item-per-order.md)) |
| 다른 서비스 스키마를 읽지 않음 | 서비스 경계 | DB 사용자 `order_user` 는 `order_svc` 권한만 ([ADR-0001](../../adr/0001-service-boundaries.md)) |

## 7. 설정 (`application.yml`)

| 키 | 기본값 | 뜻 |
|---|---|---|
| `order.pending-timeout` | `PT10M` | PENDING 이 이만큼 지나면 TIMEOUT |
| `order.timeout.scan-interval` | `1m` | 시간 초과 후보를 찾는 주기 |
| `order.timeout.scheduler-enabled` | `true` | 테스트 프로필에서 끔 |
| `opstalk.outbox.enabled` / `opstalk.idempotency.enabled` | `true` | 공통 모듈 기능 켜기 |

## 8. 테스트 지도

`order-service/src/test/java/com/opstalk/order/` · 실행 `./gradlew :order-service:test` (Testcontainers 로 PostgreSQL·Kafka 를 띄움)

| 테스트 | 확인하는 것 |
|---|---|
| `domain/OrderTest` | 전이 규칙 전부 (DB 없이) |
| `api/OrderCreateIntegrationTest` | 등록 202, 등급이 실린 OrderCreated, 같은 키 두 번이면 1건, 401·404·400 |
| `api/OrderCommandIntegrationTest` | 출고·취소·재처리, 409 조건, **출고와 취소가 동시에 오면 하나만 성공**, 3초 넘게 잠겨 있으면 ORDER_BUSY |
| `application/OrderSagaIntegrationTest` | 확정·보류·UNKNOWN_SKU, **늦게 온 결과 무시**, 중복 수신 1회 처리 |
| `application/OrderTimeoutIntegrationTest` | 10분 후 TIMEOUT, 재처리 시각부터 다시 셈, 잠금 못 잡은 건만 건너뜀 |
| `infra/OrderRepositoryIntegrationTest` | 잠금 3초 대기 후 실패, 대기 한도 원복 |

## 9. 고칠 때 어디를 보나

| 하고 싶은 일 | 손댈 곳 |
|---|---|
| 상태·전이 추가 | `Order` 메서드 → [03 1장](../../03-domain-state.md) 표 → 이벤트가 필요하면 `common` 의 `EventTypes`·페이로드 → readModel `OrderProjection`, 알림 `NotificationMessages` |
| 운영자 작업 API 추가 | `OrderController`(멱등 감싸기) → `OrderCommandService`(잠금 → 엔티티 → outbox) |
| 시간 초과 기준 변경 | `order.pending-timeout` |
| 새 재고 이벤트에 반응 | `OrderSagaListener` 의 switch → `OrderSagaService` 에 inbox·잠금 패턴 그대로 |

## 더 보기

- 흐름: [05 1·2·4·5·7장](../../05-saga-flows.md) · 경계 케이스(취소와 예약 결과가 엇갈림): [05 6장](../../05-saga-flows.md)
- 동시성·멱등: [07 3·6·7·8장](../../07-concurrency-idempotency.md)
- 다른 서비스: [readModel](readmodel.md) · [알림](notification.md) · [프론트](frontend.md) · [전체 안내서](../README.md)
