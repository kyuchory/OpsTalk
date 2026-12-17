# order-service 패키지

> 주문 서비스의 모든 패키지와 파일입니다. 흐름과 규칙은 [주문 서비스 안내서](../services/order.md)에 있습니다.
>
> 경로 기준: `order-service/src/main/java/com/opstalk/order/` · 파일 37개 · 담당 사람 1

## 1. 한눈에

![order-service 패키지](../../diagrams/order-packages.png)

- 요청은 `api` → `application` 으로, 이벤트는 `application` 의 리스너로 들어옵니다. 상태를 바꾸는 곳은 `application` 서비스(트랜잭션 경계)와 `domain/Order` 의 메서드뿐입니다.
- `infra` 의 타임아웃 스케줄러는 트리거일 뿐이고, 실제 처리는 `application/OrderTimeoutService` 가 합니다.
- 주문 상태 enum(`OrderStatus`), 채널(`OrderChannel`), 이벤트 페이로드는 이 모듈이 아니라 `common.event` 에 있습니다. 재고 서비스·에이전트와 같은 정의를 쓰기 위해서입니다.

| 패키지 | 의존하는 곳 (`import`) |
|---|---|
| `api` | `application`, `common.event`·`idempotency`·`web` |
| `application` | `domain`, `infra`, `common.event`·`outbox`·`inbox`·`trace` |
| `domain` | `common.event`(enum), `common.web`(예외 상위 클래스) |
| `infra` | `domain`, `application`(스케줄러), `common.event`·`trace` |

## 2. `api/` — HTTP 입구

Controller 와 요청·응답 DTO 입니다. 엔티티를 직접 응답하지 않고, `application` 이 돌려준 `view` 를 응답 DTO 로 바꿉니다.

| 파일 | 종류 | 설명 |
|---|---|---|
| [`OrderController`](../../../order-service/src/main/java/com/opstalk/order/api/OrderController.java) | Controller | `GET /orders`(조건·페이지), `GET /orders/{id}`, `POST /orders`·`/ship`·`/cancel`·`/retry`. 쓰기 4개는 `IdempotencyExecutor` 로 감싸 같은 키의 재요청에 같은 응답을 돌려줌 |
| [`CustomerController`](../../../order-service/src/main/java/com/opstalk/order/api/CustomerController.java) | Controller | `GET /customers`(이름 부분 일치), `GET /customers/{id}`. 조회만 있음 |
| `api/request/` (2) | record | `CreateOrderRequest`(검증 애너테이션, `toCommand()` 로 `CreateOrderCommand` 변환), `CancelOrderRequest`(선택 메모 200자, 본문 없을 때 쓰는 `EMPTY`) |
| `api/response/` (6) | record | `OrderResponse`, `OrderAcceptedResponse`(등록 202), `OrderShipResponse`, `OrderCancelResponse`(직전 상태 포함), `OrderRetryResponse`(재처리 202), `CustomerResponse`. 모두 `from(view)` 로 만듦 |

API 계약은 [06 3장](../../06-api-spec.md#3-주문-서비스) 이 원본입니다.

## 3. `application/` — 트랜잭션 경계와 유스케이스

상태를 바꾸는 모든 작업이 여기서 한 트랜잭션으로 묶입니다: 수신 기록(inbox) → 주문 잠금 → 엔티티 메서드 → 다음 이벤트(outbox).

| 파일 | 종류 | 설명 |
|---|---|---|
| [`OrderCommandService`](../../../order-service/src/main/java/com/opstalk/order/application/OrderCommandService.java) | Service | 운영자 작업: `create`·`ship`·`cancel`·`retry`. 잠금 → `Order` 메서드 → `OrderCreated`/`OrderShipped`/`OrderCancelled`/`OrderRetryRequested` outbox. API 에서 부르면 `IdempotencyExecutor` 가 연 트랜잭션에 참여 |
| [`OrderSagaListener`](../../../order-service/src/main/java/com/opstalk/order/application/OrderSagaListener.java) | Kafka 리스너 | `stock-events` 구독. 예약 결과(`StockReserved`, `StockReserveFailed`)만 `OrderSagaService` 로 넘기고 나머지는 그냥 커밋 |
| [`OrderSagaService`](../../../order-service/src/main/java/com/opstalk/order/application/OrderSagaService.java) | Service | 예약 결과 반영: inbox → 잠금 → 확정(`CONFIRMED`) 또는 보류(`STOCK_SHORT`) → `OrderConfirmed`/`OrderStockShort` outbox. 취소·타임아웃 뒤 늦게 온 결과는 상태를 바꾸지 않고 수신 기록만 남김 |
| [`OrderTimeoutService`](../../../order-service/src/main/java/com/opstalk/order/application/OrderTimeoutService.java) | Service | `findCandidates()`: 기준 시간(기본 10분)을 넘긴 `PENDING` 주문 ID, 잠그지 않음. `timeout(id)`: 한 건을 잠가 다시 확인하고 `TIMEOUT` + `OrderCancelled(reason=TIMEOUT)`. 교착을 피하려고 건마다 트랜잭션을 나눔 |
| [`OrderQueryService`](../../../order-service/src/main/java/com/opstalk/order/application/OrderQueryService.java) | Service | 원본 조회: `getOrder`, `searchOrders`(조건·페이지). 읽기 전용 트랜잭션 |
| [`CustomerQueryService`](../../../order-service/src/main/java/com/opstalk/order/application/CustomerQueryService.java) | Service | 거래처 조회: `getCustomer`, `searchCustomers` |
| [`CreateOrderCommand`](../../../order-service/src/main/java/com/opstalk/order/application/CreateOrderCommand.java) | record | 주문 등록 입력. 품명은 호출자가 재고 API 로 확인한 스냅샷이고, 품목 존재는 여기서 검사하지 않음 |
| `application/view/` (3) | record | 서비스가 돌려주는 조회 결과: `OrderView`, `OrderCancelView`(취소 직전 상태 포함), `CustomerView`. `api` 는 이것만 보고 엔티티를 모름 |

## 4. `domain/` — 상태 전이 규칙

다른 계층을 모르는 순수 규칙입니다. JPA 애너테이션 외에 Spring 타입을 쓰지 않아 단위 테스트로 바로 검사합니다.

| 파일 | 종류 | 설명 |
|---|---|---|
| [`Order`](../../../order-service/src/main/java/com/opstalk/order/domain/Order.java) | Entity | 주문(1주문 = 1품목). 상태 전이 메서드가 모두 여기 있음. 운영자 요청(`ship`, `cancel`, `retry`)이 허용되지 않으면 예외(409), 이벤트·스케줄러가 부른 전이(`confirm`, `markStockShort`, `timeout`)가 늦게 오면 `false` 를 돌려줌 |
| [`Customer`](../../../order-service/src/main/java/com/opstalk/order/domain/Customer.java) | Entity | 거래처. 시드(Flyway V2)로만 등록, 등록 API 없음. 등급(`CustomerGrade`, `common.event`)은 재처리 우선순위 판단에 쓰임 |
| [`OrderAction`](../../../order-service/src/main/java/com/opstalk/order/domain/OrderAction.java) | enum | `SHIP`·`CANCEL`·`RETRY`. 409 `INVALID_ORDER_STATE` 응답의 `details.action` 에 실림 |
| `domain/exception/` (4) | Exception | `OrderNotFoundException`·`CustomerNotFoundException`(404), `InvalidStateTransitionException`(409 `INVALID_ORDER_STATE`), `OrderBusyException`(409 `ORDER_BUSY`, 잠금 대기 3초 초과). 모두 `common.web.BusinessException` 상속 |

상태 전이 표는 [03 1장](../../03-domain-state.md) 이 원본입니다.

## 5. `infra/` — DB 접근, 잠금, 스케줄러

| 파일 | 종류 | 설명 |
|---|---|---|
| [`OrderRepository`](../../../order-service/src/main/java/com/opstalk/order/infra/OrderRepository.java) | interface (JPA) | 조회, 조건 검색(`JpaSpecificationExecutor`), 타임아웃 후보 ID 쿼리(`findTimeoutCandidates`, 인덱스 `idx_orders_status_pending`). `OrderLocking` 을 함께 상속 |
| [`OrderLocking`](../../../order-service/src/main/java/com/opstalk/order/infra/OrderLocking.java) | interface | 상태 변경 전 행 잠금 `findByIdForUpdate(id)` 와 대기 한도 상수(3초) |
| [`OrderLockingImpl`](../../../order-service/src/main/java/com/opstalk/order/infra/OrderLockingImpl.java) | class | 위 구현. 이 트랜잭션에만 `SET LOCAL lock_timeout` 을 걸고 `PESSIMISTIC_WRITE` 로 읽음. JPA 잠금 시간 힌트는 PostgreSQL 에서 무시되기 때문 |
| [`OrderSearchCondition`](../../../order-service/src/main/java/com/opstalk/order/infra/OrderSearchCondition.java) | record | 목록 조건: `ids`, `status`, `sku`, `customerId`. 값이 없는 조건은 거르지 않음. `ids` 는 에이전트가 제안 직전 원본 상태를 확인할 때 씀 |
| [`OrderSpecifications`](../../../order-service/src/main/java/com/opstalk/order/infra/OrderSpecifications.java) | class | `OrderSearchCondition` → JPA `Specification` |
| [`CustomerRepository`](../../../order-service/src/main/java/com/opstalk/order/infra/CustomerRepository.java) | interface (JPA) | 거래처 조회, 이름 부분 일치 검색 `searchByName`(이름순) |
| [`OrderTimeoutScheduler`](../../../order-service/src/main/java/com/opstalk/order/infra/OrderTimeoutScheduler.java) | Component | 1분마다 후보를 찾아 `OrderTimeoutService.timeout()` 을 한 건씩 호출. 한 건이 실패해도 나머지는 계속. 테스트 프로필에서는 꺼짐(`order.timeout.scheduler-enabled=false`) |

## 6. `config/` 와 진입점

| 파일 | 종류 | 설명 |
|---|---|---|
| [`ClockConfig`](../../../order-service/src/main/java/com/opstalk/order/config/ClockConfig.java) | Config | 현재 시각은 주입받은 `Clock` 으로. 테스트에서 시간을 고정하기 위함 ([14 3.2](../../14-code-convention.md)) |
| [`SchedulingConfig`](../../../order-service/src/main/java/com/opstalk/order/config/SchedulingConfig.java) | Config | `@EnableScheduling` (타임아웃 스케줄러용) |
| [`OrderServiceApplication`](../../../order-service/src/main/java/com/opstalk/order/OrderServiceApplication.java) | class | Spring Boot 진입점. `common` 의 outbox·inbox·멱등성·에러 처리는 자동 설정으로 붙음 |

## 더 보기

[주문 서비스 안내서](../services/order.md) · [패키지 안내서](README.md) · [common 패키지](README.md#3-다른-모양을-쓰는-모듈) · [03 1장 주문 상태](../../03-domain-state.md) · [07 3장 주문 잠금](../../07-concurrency-idempotency.md)
