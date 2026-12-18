# 주문 서비스 (order-service)

> 주문 서비스의 흐름과 규칙을 정리한 문서이다. 주문 서비스는 주문의 **원본 상태를 가진 유일한 서비스**이다. 주문을 받고, 재고 서비스의 예약 결과 이벤트로 확정·보류를 정하고, 운영자 요청으로 출고·취소·재처리를 한다.
>
> 포트 8081 · 스키마 `order_svc` · 담당 이민준 · 기준 2026-12-17 develop

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 주문은 어떤 상태를 거치는가? | `PENDING` 에서 확정·보류·시간 초과·취소로 갈라지고, 끝 상태는 3개이다 | 3장 |
| 주문 등록 뒤 확정까지 무슨 일이 일어나는가? | 등록 트랜잭션 → outbox 발행 → 재고 예약 → 결과 수신 트랜잭션, 네 단계이다 | 4장 |
| 취소와 예약 결과가 동시에 오면 어떻게 되는가? | 둘 다 주문 행을 잠가 하나씩 처리하고, 늦게 온 결과는 무시한다 | 3장, 4장 |
| 무엇을 고치려면 어디를 보는가? | 하고 싶은 일별로 손댈 곳을 9장 표에 모았다 | 9장 |

### 핵심 규칙

**1. 상태는 `Order` 엔티티의 메서드로만 바뀐다.**

바뀌면 **같은 트랜잭션에서** outbox 에 이벤트를 남긴다 ([ADR-0004](../../adr/0004-transactional-outbox.md)). 따로 남기면 DB 는 바뀌었는데 이벤트가 나가지 않는 일이 생긴다.

**2. 상태를 바꾸기 전에 주문 행을 잠근다.**

API 와 이벤트가 같은 주문을 동시에 건드리기 때문이다. 3초 안에 잠금을 얻지 못하면 API 는 409 `ORDER_BUSY` 를 돌려준다.

**3. 이벤트·스케줄러가 부른 전이는 허용되지 않아도 예외를 던지지 않는다.**

`false` 를 돌려주고 아무것도 하지 않는다. 예외를 던지면 같은 메시지를 계속 다시 받게 된다.

### 전체 그림

주문 서비스로 들어오는 길은 세 가지이다.

```
[운영자 요청]  Gateway /api/orders/** ─▶ OrderController ─▶ OrderCommandService ─▶ outbox ─▶ order-events
[재고 결과]    stock-events ─▶ OrderSagaListener ─▶ OrderSagaService ─▶ outbox ─▶ order-events
[시간 초과]    OrderTimeoutScheduler (1분마다) ─▶ OrderTimeoutService ─▶ outbox ─▶ order-events
```

> 세 길 모두 "잠금 → `Order` 메서드 → outbox" 순서를 따른다. 목록 화면용 조회는 이 서비스가 아니라 [readModel](readmodel.md)이 맡는다.

## 1. 하는 일과 하지 않는 일

하는 일 4가지와 하지 않는 일 4가지이다.

| 하는 일 | 하지 않는 일 (맡는 곳) |
|---|---|
| 주문 등록(`PENDING`), 출고·취소·재처리 API | 재고 수량 계산·예약 (재고 서비스) |
| `stock-events` 의 예약 결과로 확정(`CONFIRMED`)·보류(`STOCK_SHORT`) | 알림 문구 만들기 (알림 서비스) |
| 10분 넘게 결과가 없는 주문을 시간 초과(`TIMEOUT`)로 정리 | 목록 화면용 조회 ([readModel](readmodel.md)) |
| 상태가 바뀔 때마다 `order-events` 로 이벤트 발행 | 어느 주문을 먼저 재처리할지 고르기 (에이전트) |

## 2. 코드 지도

> 모든 패키지와 파일의 설명과 패키지 그림은 [패키지 안내서 · order](../packages/order.md)에 있다.

처음 읽을 파일 9개이다. ①②③ 순서로 읽으면 상태 규칙 → 운영자 작업 → 이벤트 수신이 이어진다.

경로 기준: `order-service/src/main/java/com/opstalk/order/`

| 순서 | 패키지 | 파일 | 요점 |
|---|---|---|---|
| ① | `domain` | [Order.java](../../../order-service/src/main/java/com/opstalk/order/domain/Order.java) | 상태 전이 규칙 전부 |
| ② | `application` | [OrderCommandService.java](../../../order-service/src/main/java/com/opstalk/order/application/OrderCommandService.java) | 등록·출고·취소·재처리. 잠금 → 엔티티 메서드 → outbox |
| ③ | `application` | [OrderSagaService.java](../../../order-service/src/main/java/com/opstalk/order/application/OrderSagaService.java) | 예약 결과 수신. inbox → 잠금 → 확정/보류 → outbox |
| | `application` | [OrderSagaListener.java](../../../order-service/src/main/java/com/opstalk/order/application/OrderSagaListener.java) | `stock-events` 구독. 이벤트 종류만 보고 ③ 으로 넘긴다 |
| | `application` | [OrderTimeoutService.java](../../../order-service/src/main/java/com/opstalk/order/application/OrderTimeoutService.java) | 시간 초과 한 건 처리 (건마다 트랜잭션) |
| | `infra` | [OrderTimeoutScheduler.java](../../../order-service/src/main/java/com/opstalk/order/infra/OrderTimeoutScheduler.java) | 1분마다 후보를 찾아 한 건씩 부른다 |
| | `infra` | [OrderLockingImpl.java](../../../order-service/src/main/java/com/opstalk/order/infra/OrderLockingImpl.java) | `SELECT … FOR UPDATE` + `lock_timeout` 3초 |
| | `api` | [OrderController.java](../../../order-service/src/main/java/com/opstalk/order/api/OrderController.java) | 쓰기 API 는 모두 `IdempotencyExecutor` 로 감싼다 |
| | `api` | `CustomerController.java` | 거래처 조회 (이름 부분 일치, ID) |

공통 모듈에서 가져다 쓰는 것은 4가지이다. 위치는 `common/src/main/java/com/opstalk/common/` 아래이다.

| 공통 장치 | 쓰임 |
|---|---|
| `OutboxAppender`, `OutboxRelay` | 이벤트 발행 |
| `InboxGuard` | 중복 수신 막기 |
| `IdempotencyExecutor` | 멱등 키 |
| `OperatorContext` | Gateway 가 넣은 운영자 ID |

## 3. 주문 상태

상태는 6개이고, 그중 끝 상태가 3개이다.

![주문 상태와 전이](../../diagrams/order-state.png)

| 상태 | 뜻 | 여기서 나가는 길 |
|---|---|---|
| `PENDING` 대기 | 재고 예약 결과를 기다린다 | 예약 성공 → 확정, 예약 실패 → 보류, 10분 초과 → 시간 초과, 취소 |
| `CONFIRMED` 확정 | 재고가 잡혔다 | 출고, 취소 (재고 측이 예약을 푼다) |
| `STOCK_SHORT` 보류 | 재고 부족 또는 없는 품목 (`shortReason`) | **재처리** → 다시 대기, 취소 |
| `SHIPPED` · `CANCELLED` · `TIMEOUT` | 끝 상태 | 없음 |

위 표에 없는 전이는 모두 거절한다. 거절하는 방식은 누가 부르느냐에 따라 다르다.

| 부르는 쪽 | 전이 | 허용되지 않을 때 |
|---|---|---|
| API | 출고·취소·재처리 | `InvalidStateTransitionException` → 409 `INVALID_ORDER_STATE` |
| 이벤트·스케줄러 | 확정·보류·시간 초과 | `PENDING` 이 아니면 `false` 를 돌려주고 아무것도 하지 않는다 |

**취소한 뒤에 예약 결과가 늦게 오는 일은 정상이다.** 그래서 이벤트 쪽은 예외 대신 `false` 를 쓴다.

**재처리하면 10분을 다시 센다.** `retryCount` 가 1 늘고 `pendingSince` 가 지금으로 바뀐다.

**거래처 이름·품명은 주문할 때 값을 복사해 둔다(스냅샷).** 나중에 거래처 정보가 바뀌어도 주문 기록은 그대로이다.

> 전이 표의 원본은 [03 1장](../../03-domain-state.md)이다. 결정 이유는 [ADR-0008](../../adr/0008-stock-short-hold-and-ai-retry.md), [ADR-0009](../../adr/0009-cancel-before-shipping.md)에 있다.

## 4. 등록에서 확정까지

단계는 10개이고, 트랜잭션은 주문 서비스 안에서 두 번 열린다.

![주문 등록에서 확정까지](../../diagrams/order-sequence.png)

| 단계 | 코드 | 일어나는 일 |
|---|---|---|
| 01–04 | `OrderController.create` → `IdempotencyExecutor.execute` → `OrderCommandService.create` | 한 트랜잭션에서 멱등 키 기록, `orders` INSERT(`PENDING`), `outbox` INSERT(`OrderCreated`). 응답 202 |
| 05 | `OutboxRelay` (공통, 0.5초 주기) | outbox 의 미발행 행을 `order-events` 로 보낸다. 키 = orderId |
| — | 재고 서비스 | 예약을 시도하고 `StockReserved` 또는 `StockReserveFailed` 를 발행한다 |
| 06–09 | `OrderSagaListener.listen` → `OrderSagaService.onStockReserved` | 한 트랜잭션에서 `processed_events` 기록 → 주문 잠금 → `confirm()` → outbox(`OrderConfirmed`) |
| 10 | `OutboxRelay` | `OrderConfirmed` 발행 → 알림·readModel 이 받는다 |

예약이 실패하면 09 에서 `markStockShort()` 와 `OrderStockShort` 가 대신 나간다. 구조는 같다.

**예약 결과를 반영하는 순간 운영자가 같은 주문을 취소할 수 있어서 잠근다.** 두 쪽이 모두 `findByIdForUpdate` 로 잠그므로, 하나가 끝난 뒤 다른 쪽이 최신 상태를 본다. 3초 안에 잠금을 얻지 못하면 API 는 409 `ORDER_BUSY` 를 돌려주고, 같은 멱등 키로 다시 보내면 처리된다.

> 잠금 규칙의 원본은 [07 3장](../../07-concurrency-idempotency.md)과 [ADR-0015](../../adr/0015-concurrency-by-target.md)이다.

## 5. 주고받는 것

API 6줄과 이벤트 두 방향이다.

### API (Gateway 경유 `/api/orders/**`, 시뮬레이터는 직접)

| 메서드 | 경로 | 성공 | 전이 | 발행 이벤트 |
|---|---|---|---|---|
| POST 🔑 | `/orders` | 202 | → `PENDING` | `OrderCreated` |
| POST 🔑 | `/orders/{id}/ship` | 200 | `CONFIRMED` → `SHIPPED` | `OrderShipped` |
| POST 🔑 | `/orders/{id}/cancel` | 200 | 출고 전 → `CANCELLED` | `OrderCancelled(OPERATOR)` |
| POST 🔑 | `/orders/{id}/retry` | 202 | `STOCK_SHORT` → `PENDING` | `OrderRetryRequested` |
| GET | `/orders/{id}`, `/orders?ids=&status=&sku=&customerId=` | 200 | 원본 조회 (에이전트가 카드를 만들 때 원본 상태 확인에 쓴다) | — |
| GET | `/customers?name=`, `/customers/{id}` | 200 | 거래처 조회 | — |

🔑 는 `Idempotency-Key` 헤더가 필수라는 뜻이다 ([ADR-0014](../../adr/0014-idempotency-key-everywhere.md)).

| 등록 채널 | 등록자 |
|---|---|
| 수동 (`channel=MANUAL`) | 운영자. 운영자 헤더가 없으면 401 |
| 시뮬레이터 (`EXTERNAL`) | null |

> 전체 명세의 원본은 [06 3장](../../06-api-spec.md)이다.

### 이벤트

| 방향 | 토픽 | 이벤트 | 받는 곳 |
|---|---|---|---|
| 발행 | `order-events` | `OrderCreated`, `OrderConfirmed`, `OrderStockShort`, `OrderRetryRequested`, `OrderShipped`, `OrderCancelled` | 재고(Created·RetryRequested·Shipped·Cancelled), 알림, readModel |
| 구독 | `stock-events` | `StockReserved`, `StockReserveFailed` | 나머지(`StockReceived` 등)는 그냥 넘긴다 |

**`OrderCancelled` 의 `reason` 값은 바꾸면 안 된다.** 운영자 취소면 `OPERATOR`, 시간 초과면 `TIMEOUT` 이고, readModel 과 알림이 이 값으로 두 경우를 구분한다.

> 필드 정의의 원본은 [04](../../04-event-contract.md)이다.

## 6. 지켜야 할 규칙

규칙 6개이다.

| 규칙 | 이유 | 어디서 지키나 |
|---|---|---|
| 상태 변경과 이벤트 기록은 한 트랜잭션 | DB 는 바뀌었는데 이벤트가 안 나가는 일을 막는다 | `OutboxAppender.append` 를 `@Transactional` 안에서 부른다 ([ADR-0004](../../adr/0004-transactional-outbox.md)) |
| 같은 이벤트는 한 번만 처리 | Kafka 는 같은 메시지를 다시 줄 수 있다 | `InboxGuard.tryMarkProcessed` 를 맨 앞에 둔다 ([ADR-0005](../../adr/0005-inbox-dedup.md)) |
| 상태를 바꾸기 전에 잠금 | API 와 이벤트가 같은 주문을 동시에 건드린다 | `OrderLocking.findByIdForUpdate` |
| 시간 초과는 건마다 트랜잭션 | 여러 주문을 한 번에 잠그면 교착 위험이 있다 | `OrderTimeoutScheduler` 가 한 건씩 부른다 |
| 주문 1건 = 품목 1개 | Saga 와 재처리 단위를 단순하게 한다 | `Order.create` ([ADR-0007](../../adr/0007-one-item-per-order.md)) |
| 다른 서비스 스키마를 읽지 않음 | 서비스 경계 | DB 사용자 `order_user` 는 `order_svc` 권한만 있다 ([ADR-0001](../../adr/0001-service-boundaries.md)) |

## 7. 설정 (`application.yml`)

키 4개이다.

| 키 | 기본값 | 뜻 |
|---|---|---|
| `order.pending-timeout` | `PT10M` | `PENDING` 이 이만큼 지나면 `TIMEOUT` |
| `order.timeout.scan-interval` | `1m` | 시간 초과 후보를 찾는 주기 |
| `order.timeout.scheduler-enabled` | `true` | 테스트 프로필에서 끈다 |
| `opstalk.outbox.enabled` / `opstalk.idempotency.enabled` | `true` | 공통 모듈 기능 켜기 |

## 8. 테스트 지도

테스트 클래스 6개이다. 경로는 `order-service/src/test/java/com/opstalk/order/`, 실행은 `./gradlew :order-service:test` 이다 (Testcontainers 로 PostgreSQL·Kafka 를 띄운다).

| 테스트 | 확인하는 것 |
|---|---|
| `domain/OrderTest` | 전이 규칙 전부 (DB 없이) |
| `api/OrderCreateIntegrationTest` | 등록 202, 등급이 실린 `OrderCreated`, 같은 키 두 번이면 1건, 401·404·400 |
| `api/OrderCommandIntegrationTest` | 출고·취소·재처리, 409 조건, **출고와 취소가 동시에 오면 하나만 성공**, 3초 넘게 잠겨 있으면 `ORDER_BUSY` |
| `application/OrderSagaIntegrationTest` | 확정·보류·`UNKNOWN_SKU`, **늦게 온 결과 무시**, 중복 수신 1회 처리 |
| `application/OrderTimeoutIntegrationTest` | 10분 후 `TIMEOUT`, 재처리 시각부터 다시 셈, 잠금 못 잡은 건만 건너뜀 |
| `infra/OrderRepositoryIntegrationTest` | 잠금 3초 대기 후 실패, 대기 한도 원복 |

## 9. 고칠 때 어디를 보나

하고 싶은 일 4가지이다. 화살표 순서대로 손댄다.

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
