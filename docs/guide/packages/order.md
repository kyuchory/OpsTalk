# order-service 패키지

> 주문 서비스의 패키지 5개와 파일 38개가 각각 무슨 일을 하는지 정리한 문서이다. 파일을 열었을 때 찾아보는 사전 역할을 하며, 흐름과 규칙은 [주문 서비스 안내서](../services/order.md)가 맡는다.
>
> 경로 기준: `order-service/src/main/java/com/opstalk/order/` · 파일 38개 · 담당 사람 1

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 주문 상태는 어디서 바뀌는가? | `application` 서비스가 트랜잭션을 열고, `domain/Order` 의 메서드가 바꾼다 | 2장, 3장 |
| 요청과 이벤트는 어디로 들어오는가? | 운영자 요청은 `api`, 재고 이벤트는 `OrderSagaListener`, 타임아웃은 `OrderTimeoutScheduler` 로 들어온다 | 0장 전체 그림 |
| 허용되지 않는 요청은 어떻게 되는가? | 운영자 요청은 409 로 거절하고, 늦게 온 이벤트는 상태를 바꾸지 않고 넘어간다 | 3.1 |
| 같은 주문을 동시에 바꾸면 어떻게 되는가? | 행 잠금을 3초 기다리고, 넘으면 409 `ORDER_BUSY` 이다 | 3.2, 4장 |

### 핵심 규칙

이 모듈의 파일은 아래 규칙 세 가지를 지킨다.

**1. 상태를 바꾸는 곳은 `application` 서비스와 `domain/Order` 두 군데뿐이다.**

`api` 와 스케줄러는 `application` 서비스만 부르고, Repository 를 직접 부르지 않는다. 트랜잭션 경계를 한 곳에 모아야 수신 기록·잠금·상태 변경·outbox 가 함께 커밋되거나 함께 롤백된다.

**2. 엔티티는 `api` 밖으로 나가지 않는다.**

`application` 은 `view` record 를 돌려주고, `api` 는 그것을 응답 DTO 로 바꾼다. 엔티티를 그대로 응답하면 엔티티 필드를 바꿀 때마다 API 계약이 함께 바뀐다.

**3. 주문 상태 enum 과 이벤트 페이로드는 이 모듈에 없다.**

`OrderStatus`, `OrderChannel`, `CustomerGrade`, 이벤트 페이로드는 `common.event` 에 있다. 재고 서비스·에이전트와 같은 정의를 쓰기 위해서이다. 이 모듈에 따로 만들면 서비스마다 값이 어긋날 수 있다. <!-- 확인 필요: 추론으로 추가 -->

### 전체 그림

![order-service 패키지](../../diagrams/order-packages.png)

입구는 세 가지이고, 모두 `application` 에서 만난다.

```
[운영자 요청]  api/OrderController ─▶ IdempotencyExecutor (TX 시작) ─▶ OrderCommandService
[재고 이벤트]  stock-events ─▶ OrderSagaListener ─▶ OrderSagaService
[타임아웃]     OrderTimeoutScheduler (1분마다) ─▶ OrderTimeoutService (건마다 TX)
```

패키지마다 하는 일과 하지 않는 일은 아래와 같다.

| 패키지 | 하는 일 | 하지 않는 일 | 의존하는 곳 (`import`) |
|---|---|---|---|
| `api` | HTTP 요청을 받아 `application` 을 부르고 응답 DTO 로 바꾼다 | 트랜잭션, 엔티티 다루기 | `application`, `common.event`·`idempotency`·`web` |
| `application` | 트랜잭션을 열고 잠금·상태 변경·outbox 를 묶는다 | 상태 전이 규칙 판단 (`Order` 가 한다) | `domain`, `infra`, `common.event`·`outbox`·`inbox`·`trace` |
| `domain` | 상태 전이 규칙을 지킨다 | 다른 계층 참조, Spring 타입 사용 (JPA 애너테이션만 쓴다) | `common.event`(enum), `common.web`(예외 상위 클래스) |
| `infra` | DB 조회·잠금, 타임아웃 스케줄 | 업무 판단 (스케줄러는 깨우기만 한다) | `domain`, `application`(스케줄러), `common.event`·`trace` |
| `config` | `Clock`, 스케줄링 설정 | — | — |

> 그림의 점선(`infra` → `application`)은 스케줄러가 서비스를 부르는 방향이다. 계층 규칙과 반대 방향이지만 의도된 것이며, 이유는 [패키지 안내서 2장](README.md#2-서비스-안의-계층-규칙)에 있다.

## 1. `api/` — HTTP 입구

파일 10개이다. Controller 2개와 요청·응답 DTO 8개로 나뉜다.

| 파일 | 경로 | 하는 일 |
|---|---|---|
| [`OrderController`](../../../order-service/src/main/java/com/opstalk/order/api/OrderController.java) | `GET /orders`, `GET /orders/{id}` | 주문 조회 (조건·페이지) |
| | `POST /orders`, `/{id}/ship`, `/{id}/cancel`, `/{id}/retry` | 쓰기 4개. 모두 `IdempotencyExecutor` 로 감싼다 |
| [`CustomerController`](../../../order-service/src/main/java/com/opstalk/order/api/CustomerController.java) | `GET /customers`, `GET /customers/{id}` | 거래처 조회 (이름 부분 일치). 쓰기는 없다 |

**쓰기 API 는 같은 키로 다시 와도 한 번만 실행된다.** `IdempotencyExecutor` 가 첫 응답을 저장해 두고, 같은 `Idempotency-Key` 의 재요청에는 저장한 응답을 돌려준다. 이 장치가 없으면 버튼 연타나 타임아웃 뒤 재시도로 같은 주문이 두 번 등록된다. <!-- 확인 필요: 추론으로 추가 -->

DTO 는 두 폴더에 있다.

| 폴더 | 파일 | 비고 |
|---|---|---|
| `api/request/` (2) | `CreateOrderRequest` | 검증 애너테이션이 있고, `toCommand()` 로 `CreateOrderCommand` 를 만든다 |
| | `CancelOrderRequest` | 선택 메모(200자). 본문이 없으면 `EMPTY` 를 쓴다 |
| `api/response/` (6) | `OrderResponse`, `OrderShipResponse`, `CustomerResponse` | 조회·출고 응답 |
| | `OrderAcceptedResponse`, `OrderRetryResponse` | 등록·재처리 응답 (202) |
| | `OrderCancelResponse` | 취소 응답. 취소 직전 상태를 함께 담는다 |

> 응답 DTO 6개는 모두 `from(view)` 로 만든다. API 계약의 원본은 [06 3장](../../06-api-spec.md#3-주문-서비스)이다.

## 2. `application/` — 트랜잭션 경계

파일 11개이다. 상태를 바꾸는 파일 4개와 조회·입출력·지표 파일 7개로 나뉜다.

**상태를 바꾸는 작업은 모두 한 트랜잭션 안에서 같은 순서를 따른다.**

```
수신 기록(inbox) ─▶ 주문 잠금 ─▶ Order 메서드 ─▶ 다음 이벤트(outbox)
```

넷이 한 트랜잭션이라 하나가 실패하면 모두 롤백된다. 상태는 바뀌었는데 이벤트가 나가지 않는 일이 생기지 않는다.

### 2.1 상태를 바꾸는 파일

| 파일 | 종류 | 하는 일 | 남기는 이벤트 (outbox) |
|---|---|---|---|
| [`OrderCommandService`](../../../order-service/src/main/java/com/opstalk/order/application/OrderCommandService.java) | Service | 운영자 작업 `create`·`ship`·`cancel`·`retry`. API 에서 부르면 `IdempotencyExecutor` 가 연 트랜잭션에 참여한다 | `OrderCreated`, `OrderShipped`, `OrderCancelled`, `OrderRetryRequested` |
| [`OrderSagaListener`](../../../order-service/src/main/java/com/opstalk/order/application/OrderSagaListener.java) | Kafka 리스너 | `stock-events` 를 구독한다. 예약 결과 두 가지(`StockReserved`, `StockReserveFailed`)만 `OrderSagaService` 로 넘기고 나머지는 그냥 커밋한다 | — |
| [`OrderSagaService`](../../../order-service/src/main/java/com/opstalk/order/application/OrderSagaService.java) | Service | 예약 결과를 반영해 확정(`CONFIRMED`)하거나 보류(`STOCK_SHORT`)한다 | `OrderConfirmed`, `OrderStockShort` |
| [`OrderTimeoutService`](../../../order-service/src/main/java/com/opstalk/order/application/OrderTimeoutService.java) | Service | `findCandidates()` 로 기준 시간(기본 10분)을 넘긴 `PENDING` 주문 ID 를 잠그지 않고 찾는다. `timeout(id)` 는 한 건을 잠가 다시 확인한 뒤 `TIMEOUT` 으로 바꾼다 | `OrderCancelled(reason=TIMEOUT)` |

**취소·타임아웃 뒤에 늦게 온 예약 결과는 상태를 바꾸지 않는다.** `OrderSagaService` 는 수신 기록만 남기고 끝낸다. 늦게 온 결과로 상태를 바꾸면 이미 취소된 주문이 다시 확정될 수 있다. <!-- 확인 필요: 추론으로 추가 -->

**타임아웃은 건마다 트랜잭션을 나눈다.** 후보를 한 트랜잭션에서 한꺼번에 잠그면 교착 상태가 생길 수 있다.

### 2.2 조회와 입출력 파일

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`OrderQueryService`](../../../order-service/src/main/java/com/opstalk/order/application/OrderQueryService.java) | Service | 주문 원본 조회 `getOrder`, `searchOrders`(조건·페이지). 읽기 전용 트랜잭션이다 |
| [`CustomerQueryService`](../../../order-service/src/main/java/com/opstalk/order/application/CustomerQueryService.java) | Service | 거래처 조회 `getCustomer`, `searchCustomers` |
| [`CreateOrderCommand`](../../../order-service/src/main/java/com/opstalk/order/application/CreateOrderCommand.java) | record | 주문 등록 입력 |
| `application/view/` (3) | record | 서비스가 돌려주는 조회 결과 `OrderView`, `OrderCancelView`, `CustomerView` |
| [`OrderSagaMetrics`](../../../order-service/src/main/java/com/opstalk/order/application/OrderSagaMetrics.java) | Component | Saga 시간 지표 `opstalk.order.saga`. `OrderSagaService` 가 확정·보류할 때 `pendingSince` 부터 걸린 시간을 커밋된 뒤 기록한다 ([11 9.1](../../11-infra-local.md)) |

**주문 등록은 품목이 있는지 검사하지 않는다.** 품명은 호출자가 재고 API 로 확인한 스냅샷이다. 품목 확인은 이 서비스가 아니라 재고 서비스의 예약 단계에서 일어난다. <!-- 확인 필요: 추론으로 추가 -->

> `api` 는 `view/` 의 record 만 보고 엔티티를 모른다. `OrderCancelView` 는 취소 직전 상태를 함께 담는다.

## 3. `domain/` — 상태 전이 규칙

파일 7개이다. 엔티티 2개, enum 1개, 예외 4개이다. 다른 계층을 모르는 순수 규칙이며, JPA 애너테이션 외에 Spring 타입을 쓰지 않아 단위 테스트로 바로 검사한다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`Order`](../../../order-service/src/main/java/com/opstalk/order/domain/Order.java) | Entity | 주문 (1주문 = 1품목). 상태 전이 메서드가 모두 여기 있다 (3.1) |
| [`Customer`](../../../order-service/src/main/java/com/opstalk/order/domain/Customer.java) | Entity | 거래처. 시드(Flyway V2)로만 등록하며 등록 API 는 없다. 등급(`CustomerGrade`, `common.event`)은 재처리 우선순위 판단에 쓴다 |
| [`OrderAction`](../../../order-service/src/main/java/com/opstalk/order/domain/OrderAction.java) | enum | `SHIP`·`CANCEL`·`RETRY`. 409 `INVALID_ORDER_STATE` 응답의 `details.action` 에 실린다 |

### 3.1 `Order` 의 전이 메서드

**누가 부르느냐에 따라 거절 방식이 다르다.** 운영자 요청은 예외로 거절해 화면에 이유를 알리고, 이벤트·스케줄러가 부른 전이는 `false` 를 돌려 넘어간다.

| 부르는 쪽 | 메서드 | 허용 상태 | 허용되지 않을 때 |
|---|---|---|---|
| 운영자 | `ship` | `CONFIRMED` | 409 `INVALID_ORDER_STATE` |
| 운영자 | `cancel` | `PENDING`, `STOCK_SHORT`, `CONFIRMED` | 409 `INVALID_ORDER_STATE` |
| 운영자 | `retry` | `STOCK_SHORT` | 409 `INVALID_ORDER_STATE` |
| 재고 이벤트 | `confirm`, `markStockShort` | `PENDING` | `false` |
| 스케줄러 | `timeout` | `PENDING` | `false` |

위 표에 없는 전이는 모두 거절한다. 이벤트 쪽이 예외를 던지면 트랜잭션이 롤백되고 리스너가 같은 이벤트를 다시 시도하게 된다. <!-- 확인 필요: 추론으로 추가 -->

> `cancel` 은 취소 직전 상태를 돌려준다. 상태 전이 표의 원본은 [03 1장](../../03-domain-state.md)이다.

### 3.2 예외

`domain/exception/` (4) 의 예외는 모두 `common.web.BusinessException` 을 상속한다.

| 예외 | HTTP | 언제 |
|---|---|---|
| `OrderNotFoundException` | 404 | 없는 주문 |
| `CustomerNotFoundException` | 404 | 없는 거래처 |
| `InvalidStateTransitionException` | 409 `INVALID_ORDER_STATE` | 지금 상태에서 허용되지 않는 운영자 요청 |
| `OrderBusyException` | 409 `ORDER_BUSY` | 다른 작업이 같은 주문을 잡고 있어 잠금 대기 3초를 넘겼을 때 |

## 4. `infra/` — DB 접근, 잠금, 스케줄러

파일 7개이다. 저장소 2개, 잠금 2개, 검색 조건 2개, 스케줄러 1개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`OrderRepository`](../../../order-service/src/main/java/com/opstalk/order/infra/OrderRepository.java) | interface (JPA) | 조회, 조건 검색(`JpaSpecificationExecutor`), 타임아웃 후보 ID 쿼리 `findTimeoutCandidates`. `OrderLocking` 을 함께 상속한다 |
| [`CustomerRepository`](../../../order-service/src/main/java/com/opstalk/order/infra/CustomerRepository.java) | interface (JPA) | 거래처 조회, 이름 부분 일치 검색 `searchByName`(이름순) |
| [`OrderLocking`](../../../order-service/src/main/java/com/opstalk/order/infra/OrderLocking.java) | interface | 상태 변경 전 행 잠금 `findByIdForUpdate(id)` 와 대기 한도 상수(3초) |
| [`OrderLockingImpl`](../../../order-service/src/main/java/com/opstalk/order/infra/OrderLockingImpl.java) | class | 위 구현 |
| [`OrderSearchCondition`](../../../order-service/src/main/java/com/opstalk/order/infra/OrderSearchCondition.java) | record | 목록 조건 `ids`, `status`, `sku`, `customerId`. 값이 없는 조건은 거르지 않는다 |
| [`OrderSpecifications`](../../../order-service/src/main/java/com/opstalk/order/infra/OrderSpecifications.java) | class | `OrderSearchCondition` 을 JPA `Specification` 으로 바꾼다 |
| [`OrderTimeoutScheduler`](../../../order-service/src/main/java/com/opstalk/order/infra/OrderTimeoutScheduler.java) | Component | 1분마다 후보를 찾아 `OrderTimeoutService.timeout()` 을 한 건씩 부른다 |

**잠금 대기 한도는 JPA 힌트가 아니라 `SET LOCAL lock_timeout` 으로 건다.** JPA 의 잠금 시간 힌트는 PostgreSQL 에서 무시되어, 힌트만 쓰면 한도 없이 기다린다. 그래서 `OrderLockingImpl` 은 이 트랜잭션에만 `lock_timeout` 을 걸고 `PESSIMISTIC_WRITE` 로 읽는다.

**스케줄러는 깨우기만 하고 판단하지 않는다.** 한 건이 실패해도 나머지는 계속 처리하고, 실패한 건은 다음 주기에 다시 후보가 된다. 테스트 프로필에서는 `order.timeout.scheduler-enabled=false` 로 꺼진다.

> 타임아웃 후보 쿼리는 인덱스 `idx_orders_status_pending` 을 쓴다. `OrderSearchCondition.ids` 는 에이전트가 제안 직전에 원본 상태를 확인할 때 쓴다.

## 5. `config/` 와 진입점

파일 3개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`ClockConfig`](../../../order-service/src/main/java/com/opstalk/order/config/ClockConfig.java) | Config | 현재 시각을 주입받는 `Clock` 으로 제공한다. 테스트에서 시간을 고정하기 위해서이다 ([14 3.2](../../14-code-convention.md)) |
| [`SchedulingConfig`](../../../order-service/src/main/java/com/opstalk/order/config/SchedulingConfig.java) | Config | `@EnableScheduling` (타임아웃 스케줄러용) |
| [`OrderServiceApplication`](../../../order-service/src/main/java/com/opstalk/order/OrderServiceApplication.java) | class | Spring Boot 진입점 |

> `common` 의 outbox·inbox·멱등성·에러 처리는 이 모듈에 코드가 없고 자동 설정으로 붙는다.

## 더 보기

[주문 서비스 안내서](../services/order.md) · [패키지 안내서](README.md) · [common 패키지](common.md) · [03 1장 주문 상태](../../03-domain-state.md) · [07 3장 주문 잠금](../../07-concurrency-idempotency.md)
