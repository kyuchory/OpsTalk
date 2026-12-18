# 재고 서비스 (stock-service)

> 재고 서비스의 흐름과 규칙을 정리한 문서이다. 재고 서비스는 품목별 재고 수량의 **원본**을 가진 서비스이다. 주문 이벤트를 받아 재고를 예약·해제·출고 차감하고, 결과를 `stock-events` 로 알린다. 입고 API 도 여기에 있다.
>
> 포트 8082 · 스키마 `stock_svc` · 담당 신규철 · 기준 2026-12-17 develop (코드를 읽고 정리했다)

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 재고 예약은 어떻게 이뤄지는가? | 가용 수량 검사와 변경을 조건부 UPDATE 한 문장으로 한다 | 3장 |
| 같은 재고에 주문 두 건이 동시에 오면 어떻게 되는가? | 한 건만 성공한다. DB 가 행을 잠근 채 검사하고 바꾸기 때문이다 | 3장 |
| 취소가 예약보다 먼저 오면 어떻게 되는가? | 방어행을 남겨 늦게 온 예약을 막는다 | 4장 |
| 초기 재고는 어떻게 들어가는가? | SQL 이 아니라 입고 로직으로 넣는다 | 5장 |

### 핵심 규칙

**1. 수량은 조건부 UPDATE 로만 바꾼다.**

"읽고 → 계산하고 → 쓰는" 방식이면 동시 예약이 서로 덮어써 둘 다 성공할 수 있다.

**2. 잠금 순서는 항상 `stock_reservation` → `stock` 이다.**

모든 메서드가 같은 순서로 잡으므로 서로 기다리다 멈추는(교착) 일이 없다.

**3. 결과 이벤트는 같은 트랜잭션의 outbox 로 남기고, 키는 orderId 이다.**

수량은 바뀌었는데 알림이 안 가는 일을 막고, 같은 주문의 결과가 순서대로 주문 서비스에 가게 한다.

### 전체 그림

```
[주문 이벤트]  order-events ─▶ StockSagaListener ─▶ ReservationService ─▶ 조건부 UPDATE ─▶ outbox ─▶ stock-events
[입고]         Gateway /api/stocks/** ─▶ StockController ─▶ StockCommandService ─▶ receive SQL ─▶ outbox ─▶ stock-events
[시작 시드]    StockSeedRunner ─▶ StockCommandService (입고와 같은 길)
```

수량은 세 개이다.

| 수량 | 뜻 |
|---|---|
| `on_hand` | 창고 실재고 |
| `reserved` | 확정 주문이 잡아 둔 수량 |
| `available = on_hand − reserved` | 새 주문이 쓸 수 있는 수량 |

> 수량이 바뀔 때마다 `version` 이 1 오르고, 이 값이 이벤트의 `snapshot.stockVersion` 으로 나간다. readModel 은 이 값으로 옛 이벤트를 거른다 ([readmodel.md 3장](readmodel.md#3-반영-규칙)).

## 1. 하는 일과 하지 않는 일

하는 일 4가지와 하지 않는 일 3가지이다.

| 하는 일 | 하지 않는 일 (맡는 곳) |
|---|---|
| `order-events` 구독 → 예약(Created·RetryRequested), 해제(Cancelled), 출고 차감(Shipped) | 주문 상태 바꾸기 (결과 이벤트만 보내고 주문 서비스가 바꾼다) |
| 입고 API → 실재고 증가 + `StockReceived` | 품목 등록 (Flyway 시드로만) |
| 재고·품목·입고 이력 조회 API | 재처리할 주문 고르기 (에이전트) |
| 시작할 때 초기 재고를 **입고 로직으로** 넣기 | |

## 2. 코드 지도

> 모든 패키지와 파일의 설명과 패키지 그림은 [패키지 안내서 · stock](../packages/stock.md)에 있다.

처음 읽을 파일 9개이다. ①②③ 순서로 읽으면 예약 흐름 → 수량 SQL → 예약 행 상태가 이어진다.

경로 기준: `stock-service/src/main/java/com/opstalk/stock/`

| 순서 | 패키지 | 파일 | 요점 |
|---|---|---|---|
| | `application` | [StockSagaListener.java](../../../stock-service/src/main/java/com/opstalk/stock/application/StockSagaListener.java) | `order-events` 구독. 이벤트 종류로 ① 의 메서드를 고른다 |
| ① | `application` | [ReservationService.java](../../../stock-service/src/main/java/com/opstalk/stock/application/ReservationService.java) | `reserve` · `release` · `ship`. inbox → 예약 행 잠금 → 조건부 UPDATE → outbox |
| ② | `infra` | [StockQuantityUpdatesImpl.java](../../../stock-service/src/main/java/com/opstalk/stock/infra/StockQuantityUpdatesImpl.java) | 수량을 바꾸는 SQL 네 개 (`UPDATE … RETURNING`). 수량은 **여기서만** 바뀐다 |
| ③ | `domain` | [StockReservation.java](../../../stock-service/src/main/java/com/opstalk/stock/domain/StockReservation.java) | 주문별 예약 행 (orderId PK). `RESERVED` → `RELEASED` / `SHIPPED`, 방어행(tombstone) |
| | `domain` | `Stock.java` | 조회 전용 엔티티. 변경 감지로 수량을 바꾸지 않는다 |
| | `application` | [StockCommandService.java](../../../stock-service/src/main/java/com/opstalk/stock/application/StockCommandService.java) | 입고, 초기 재고 시드 |
| | `infra` | `StockSeedRunner.java` | 입고 이력이 비어 있으면 A-100: 20, B-200: 5, C-300: 300 입고 |
| | `infra` | `LockTimeouts.java` | 이 트랜잭션의 잠금 대기를 3초로 한다 (`SET LOCAL lock_timeout`) |
| | `api` | `StockController.java`, `ProductController.java` | 조회, 입고(🔑 멱등) |

## 3. 예약

단계는 10개이다. 성공하면 06–07, 가용이 부족하면 08–10 으로 갈라진다.

![재고 예약 (성공과 가용 부족)](../../diagrams/stock-sequence.png)

| 단계 | 코드 | 요점 |
|---|---|---|
| 01 | `StockSagaListener.listen` → `ReservationService.reserve` | 맨 앞에서 `InboxGuard.tryMarkProcessed`. 같은 이벤트면 여기서 끝난다 |
| 02–03 | `reservations.findByIdForUpdate(orderId)` | 이 주문의 예약 행이 이미 있으면 아래 표를 따른다 |
| — | `products.existsById(sku)` | 없는 품목이면 `StockReserveFailed(UNKNOWN_SKU)` |
| 04–05 | `stocks.reserveIfAvailable` | 아래 SQL 한 문장. 바뀐 행이 있으면 바뀐 뒤 수치를 돌려준다 |
| 06–07 | `StockReservation.reserved` 저장, outbox `StockReserved` | 키 = orderId (주문 서비스에 순서대로 도착한다) |
| 08–10 | 0행이면 | `StockReserveFailed(INSUFFICIENT, available)`. 수량은 그대로이다 |

| 이미 있는 예약 행 | 처리 |
|---|---|
| `RESERVED` | 결과만 다시 보낸다 |
| 해제·출고됐거나 방어행 | 무시한다 |

```sql
UPDATE stock
   SET reserved = reserved + :qty, version = version + 1, updated_at = now()
 WHERE sku = :sku
   AND on_hand - reserved >= :qty        -- 가용이 충분할 때만
RETURNING on_hand, reserved, version
```

**조건을 UPDATE 문 안에 넣어 한 건만 성공하게 한다.** "읽고 → 계산하고 → 쓰는" 방식이면 가용 10개에 8개짜리 주문 두 건이 동시에 와서 둘 다 성공할 수 있다. 조건을 UPDATE 문 안에 넣으면 DB 가 행을 잠근 채 검사하고 바꾼다. 테스트 `가용_10에_8개_주문_2건이_동시에_와도_1건만_예약된다` 가 이것을 확인한다.

**그래도 숫자가 음수가 되는 일은 DB `CHECK` 제약(`reserved ≤ on_hand` 등)이 마지막으로 막는다.**

> 근거는 [07 4장](../../07-concurrency-idempotency.md), [ADR-0015](../../adr/0015-concurrency-by-target.md)이다.

## 4. 해제와 출고

경우는 3가지이다.

| 이벤트 | 메서드 | 동작 |
|---|---|---|
| `OrderCancelled` | `release` | 예약 행이 `RESERVED` 면 `RELEASED` + `reserved −= qty` + `StockReleased`. 이미 풀렸으면 무시한다 |
| `OrderCancelled` (예약 행 없음) | `release` → `saveTombstone` | 취소가 예약보다 먼저 도착한 경우이다. 아래 문단 |
| `OrderShipped` | `ship` | `RESERVED` → `SHIPPED` + `on_hand −= qty, reserved −= qty` + `StockShipped` |

**취소가 예약보다 먼저 오면 방어행을 남긴다.** 수량 0, `RELEASED` 인 행이다. 늦게 온 예약 이벤트가 02 단계에서 이 행을 보고 예약하지 않는다. 없는 품목이면 FK 때문에 남기지 않는다.

**출고할 예약이 없으면 예외를 던진다.** 생기면 안 되는 상황이라, 재시도한 뒤 로그로 남긴다.

**잠금 순서는 항상 `stock_reservation` → `stock` 이다.** 모든 메서드가 같은 순서로 잡으므로 교착이 없다.

> 예약 행 상태의 원본은 [03 2장](../../03-domain-state.md)이고, 엇갈림 사례는 [05 6장](../../05-saga-flows.md)에 있다.

## 5. 입고

`POST /stocks/{sku}/receipts` 🔑 → `StockCommandService.receive` 는 5단계이다.

```
① 품목 확인 (없으면 404 PRODUCT_NOT_FOUND)
② receive SQL: on_hand += qty, version + 1
③ stock_receipt 이력 저장 (입고자 = 운영자 ID, 시드는 0)
④ outbox StockReceived (키 = sku, 품목명과 수치 포함) ─▶ 알림 "A-100 50개 입고", readModel 반영
⑤ 201 + 변경 후 재고
```

**입고 뒤 재처리 카드는 에이전트가 낸다.** 입고가 끝나면 에이전트가 그 품목의 보류 주문 재처리 카드를 이어서 낸다(후속 제안, [agent.md 5장](agent.md#5-후속-제안-입고--재처리-카드)). 재고 서비스는 이것을 모른다.

**초기 재고는 SQL 이 아니라 입고로 넣는다.** 이벤트가 있어야 readModel 이 채워지기 때문이다 ([ADR-0021](../../adr/0021-seed-stock-through-receive.md)).

## 6. 주고받는 것

API 5줄과 이벤트 세 줄이다.

### API (Gateway 경유 `/api/stocks/**`, `/api/products/**`)

| 메서드 | 경로 | 성공 | 비고 |
|---|---|---|---|
| GET | `/stocks/{sku}` | 200 | 원본 재고 (에이전트 `get_stock` 이 쓴다) |
| GET | `/stocks?skus=A-100,B-200` | 200 | 다건, 최대 100. 없는 sku 는 빠진다 |
| POST 🔑 | `/stocks/{sku}/receipts` | 201 | 입고. 운영자 헤더가 없으면 401 |
| GET | `/stocks/{sku}/receipts?page=&size=` | 200 | 입고 이력, 최신순 |
| GET | `/products?q=` | 200 | 품목 검색 (sku·이름 부분 일치) |

> 전체 명세의 원본은 [06 4장](../../06-api-spec.md)이다.

### 이벤트

| 방향 | 토픽 | 이벤트 | 키 |
|---|---|---|---|
| 구독 | `order-events` | `OrderCreated`, `OrderRetryRequested`, `OrderCancelled`, `OrderShipped` | |
| 발행 | `stock-events` | `StockReserved`, `StockReserveFailed`, `StockReleased`, `StockShipped` | orderId |
| 발행 | `stock-events` | `StockReceived` | sku |

수치가 바뀌는 이벤트에는 모두 `snapshot { onHand, reserved, available, stockVersion }` 이 실린다.

> 필드의 원본은 [04 5장](../../04-event-contract.md)이다.

## 7. 지켜야 할 규칙

규칙 5개이다.

| 규칙 | 이유 | 어디서 |
|---|---|---|
| 수량은 조건부 UPDATE 로만 | 동시 예약이 서로 덮어쓰지 않게 한다 | `StockQuantityUpdatesImpl` |
| 이벤트는 한 번만 처리, 늦게 온 것은 무시 | Kafka 재전달, 취소·예약 엇갈림 | `InboxGuard`, `StockReservation` 의 `boolean` 전이 |
| 잠금 순서 예약 행 → 재고 | 교착 방지 | `ReservationService` 모든 메서드 |
| 결과 이벤트는 같은 트랜잭션의 outbox | 수량은 바뀌었는데 알림이 안 가는 일을 막는다 | [ADR-0004](../../adr/0004-transactional-outbox.md) |
| 결과 이벤트 키는 orderId | 같은 주문의 결과가 순서대로 주문 서비스에 간다 | `ReservationService.key` |

## 8. 설정 · 테스트

설정 키 1개, 테스트 클래스 3개이다. 실행은 `./gradlew :stock-service:test` 이다.

| 키 | 기본값 | 뜻 |
|---|---|---|
| `stock.seed.enabled` | `true` | 입고 이력이 비어 있으면 초기 재고를 입고한다 (테스트에서 끈다) |

| 테스트 | 확인하는 것 |
|---|---|
| `infra/StockRepositoryIntegrationTest` | SQL 네 개, **동시 예약 2건 중 1건만**, CHECK 제약이 음수를 막음 |
| `application/ReservationSagaIntegrationTest` | 예약·실패·해제·출고, **취소가 먼저 오면 방어행**, 중복 이벤트 1회, 재처리 요청 |
| `api/StockApiIntegrationTest` | 입고 201·멱등·404·401, `StockReceived` 발행, 조회, 시드는 이력이 비었을 때만 |

## 9. 고칠 때 어디를 보나

하고 싶은 일 3가지이다.

| 하고 싶은 일 | 손댈 곳 |
|---|---|
| 새 주문 이벤트에 반응 | `StockSagaListener` switch → `ReservationService` 에 inbox → 잠금 → SQL → outbox 패턴 |
| 수량 규칙 변경 | `StockQuantityUpdatesImpl` SQL + `V*__…sql` CHECK 제약 |
| 품목 추가 | `V2__seed_products.sql` 다음 번호의 마이그레이션 (등록 API 없음) |

## 더 보기

[03 2장 예약 상태](../../03-domain-state.md) · [05 Saga 흐름](../../05-saga-flows.md) · [07 4장 조건부 UPDATE](../../07-concurrency-idempotency.md) · [주문](order.md) · [readModel](readmodel.md) · [전체 안내서](../README.md)
