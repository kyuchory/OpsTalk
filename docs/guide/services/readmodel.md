# readModel 프로젝터 (readmodel-projector)

> readModel 프로젝터의 흐름과 규칙을 정리한 문서이다. 프로젝터는 주문·재고 이벤트를 받아 **조회 전용 테이블 두 개**(`order_status`, `stock_snapshot`)를 만든다. 에이전트와 대시보드는 원본 서비스 대신 이 테이블을 읽어, 조회가 몰려도 주문·재고 DB 에 부하가 가지 않는다 (CQRS).
>
> 포트 8085 · 스키마 `readmodel` · 담당 이민준 · 기준 2026-12-17 develop

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 이벤트가 어떻게 테이블이 되는가? | 주문은 받은 순서대로 상태를 덮어쓰고, 재고는 더 새 버전일 때만 수치를 덮어쓴다 | 3장 |
| 이 테이블은 원본보다 얼마나 늦는가? | 0.5–2초 늦을 수 있다 | 1장 |
| 늦은 값으로 AI 가 잘못 실행할 수 있는가? | 아니다. 카드를 만들 때 원본을 다시 조회하고, 실행할 때 원본 서비스가 다시 검사한다 | 1장 |
| 테이블을 처음부터 다시 만들 수 있는가? | 있다. 토픽 보관 기간(7일) 안의 이벤트로 다시 쌓는다 | 5장 |

### 핵심 규칙

**1. 재고는 더하지 않고 덮어쓰며, 버전을 비교한다.**

더하면 중복이나 순서 뒤바뀜에 값이 틀어진다.

**2. 이 스키마에 쓰는 것은 프로젝터뿐이다.**

원본은 각 서비스에 있고, 여기는 사본이다. 에이전트 DB 사용자는 SELECT 권한만 있다.

**3. AI 는 이 테이블로 제안만 한다.**

그래서 잠깐 늦어도 잘못 실행되지 않는다 ([ADR-0006](../../adr/0006-readmodel-projection.md)).

### 전체 그림

```
[주문]  order-events ─▶ ReadModelEventListener ─▶ OrderProjection ─▶ order_status    (받은 순서대로 덮어쓰기)
[재고]  stock-events ─▶ ReadModelEventListener ─▶ StockProjection ─▶ stock_snapshot  (새 버전만 덮어쓰기)
[읽기]  에이전트 도구 · 대시보드 ─▶ ReadModelQueries ─▶ 두 테이블 (SELECT 만)
```

> 그림은 2장에 있다. 이 서비스는 조회 API 도, 이벤트 발행도 하지 않는다.

## 1. 하는 일과 하지 않는 일

하는 일 3가지와 하지 않는 일 3가지이다.

| 하는 일 | 하지 않는 일 |
|---|---|
| `order-events`·`stock-events` 구독 → 두 테이블에 반영 | 조회 API (에이전트의 `/agent/views/*` 가 이 테이블을 읽는다) |
| 주문: 받은 순서대로 상태 덮어쓰기 | 이벤트 발행 |
| 재고: **더 새 버전일 때만** 수치 덮어쓰기 | 원본과 다르면 바로잡기 (원본이 기준이고, 이 테이블은 0.5–2초 늦을 수 있다) |

**AI 는 이 테이블로 제안만 한다.** 카드를 만들 때 원본을 다시 조회하고, 실행할 때는 주문·재고 서비스가 상태를 다시 검사한다.

## 2. 흐름

> 모든 패키지와 파일의 설명과 패키지 그림은 [패키지 안내서 · readmodel](../packages/readmodel.md)에 있다.

파일 5개를 거친다.

![이벤트에서 조회 테이블까지](../../diagrams/readmodel-flow.png)

경로 기준: `readmodel-projector/src/main/java/com/opstalk/projector/`

| 파일 | 요점 |
|---|---|
| [ReadModelEventListener.java](../../../readmodel-projector/src/main/java/com/opstalk/projector/application/ReadModelEventListener.java) | 두 토픽 구독 (그룹 `readmodel-projector`). 토픽 이름으로 프로젝션을 고른다 |
| [OrderProjection.java](../../../readmodel-projector/src/main/java/com/opstalk/projector/application/OrderProjection.java) | inbox → 이벤트 종류별 switch → `order_status` INSERT/UPDATE |
| [StockProjection.java](../../../readmodel-projector/src/main/java/com/opstalk/projector/application/StockProjection.java) | inbox → 페이로드의 `snapshot` 을 꺼내 `upsertIfNewer` |
| [OrderStatusRepository.java](../../../readmodel-projector/src/main/java/com/opstalk/projector/infra/OrderStatusRepository.java) | `insertPending`(이미 있으면 그대로), `updateStatus` |
| [StockSnapshotRepository.java](../../../readmodel-projector/src/main/java/com/opstalk/projector/infra/StockSnapshotRepository.java) | `upsertIfNewer`(버전 비교), `fillProductNameIfMissing` |

**JPA 없이 `JdbcTemplate` 로 SQL 을 바로 쓴다.** 엔티티로 읽고 고칠 필요가 없고, `ON CONFLICT … WHERE` 한 문장으로 버전 비교까지 끝나기 때문이다.

## 3. 반영 규칙

주문 이벤트 6종과 재고 이벤트 5종의 반영 규칙이다.

### 주문 → `order_status`

| 이벤트 | 반영 |
|---|---|
| `OrderCreated` | `PENDING` 행 생성 (거래처 등급·품명 포함). 같은 주문이 이미 있으면 그대로 |
| `OrderConfirmed` | `CONFIRMED` |
| `OrderStockShort` | `STOCK_SHORT` + `short_reason` |
| `OrderRetryRequested` | `PENDING`, `short_reason` 지움 |
| `OrderShipped` | `SHIPPED` |
| `OrderCancelled` | `reason=TIMEOUT` 이면 `TIMEOUT`, 아니면 `CANCELLED` |

**주문 이벤트는 받은 순서대로 덮어써도 된다.** 키가 모두 `orderId` 라 같은 주문의 이벤트는 같은 파티션에 들어가고, 보낸 순서대로 오기 때문이다.

### 재고 → `stock_snapshot`

재고 이벤트(`StockReserved`·`Released`·`Shipped`·`Received`)에는 그 순간의 **최종 수치**(`onHand`·`reserved`·`available`·`stockVersion`)가 실려 있다. 변화량을 더하지 않고 이 값으로 덮어쓴다.

```sql
INSERT INTO stock_snapshot (...) VALUES (...)
ON CONFLICT (sku) DO UPDATE SET ...
WHERE stock_snapshot.stock_version < EXCLUDED.stock_version   -- 더 새 버전만
```

**재고 이벤트는 순서가 바뀌어 도착할 수 있어서 버전을 비교한다.** 재고 이벤트의 키는 섞여 있다.

| 재고 이벤트 | Kafka 키 |
|---|---|
| 입고 | `sku` |
| 예약·해제·출고 | `orderId` |

그래서 같은 품목이라도 다른 파티션으로 간다. 재고 서비스가 수치를 바꿀 때마다 올리는 `stock_version` 으로 옛 값이 새 값을 덮지 않게 한다.

| 경우 | 처리 |
|---|---|
| `StockReserveFailed` | 수치가 바뀌지 않아 `snapshot` 이 없다. 수신 기록만 남긴다 |
| 품목명 | `StockReceived` 에만 있다. 행이 이미 있는데 품목명이 비었으면 `OrderCreated` 의 `productName` 으로 채운다 (그림의 점선) |

> 반영 규칙의 원본은 [09 3·4장](../../09-readmodel.md)이다.

## 4. 누가 읽나

읽는 곳은 두 군데이다.

| 읽는 곳 | 코드 | 용도 |
|---|---|---|
| 에이전트 도구 | `agent-service/.../readmodel/ReadModelQueries.java` | "A-100 재고 몇 개야?", 보류 주문 목록, 재처리 후보 |
| 대시보드 화면 | `GET /api/agent/views/{stocks, orders, stock-short-summary}` → `ViewController` | 재고 탭·주문 탭·보류 요약 |

> 에이전트 DB 사용자는 `readmodel` 스키마에 **SELECT 권한만** 있다. 쓰는 곳은 이 프로젝터 하나뿐이다.

## 5. 다시 만들기 (재구축)

테이블 구조를 바꿨거나 값이 의심되면 4단계로 처음부터 다시 쌓는다.

```
① 프로젝터 중지
② TRUNCATE order_status, stock_snapshot, processed_events;
③ 컨슈머 그룹 readmodel-projector 오프셋을 처음으로 (--reset-offsets --to-earliest)
④ 프로젝터 시작
```

**토픽 보관 기간(7일) 안의 이벤트만 다시 읽을 수 있다.** 초기 재고를 SQL 이 아니라 입고 로직으로 넣는 이유도 이것이다. 이벤트가 있어야 readModel 이 채워진다.

> 근거는 [ADR-0021](../../adr/0021-seed-stock-through-receive.md), [09 6장](../../09-readmodel.md)이다.

## 6. 지켜야 할 규칙

규칙 4개이다.

| 규칙 | 이유 |
|---|---|
| 같은 이벤트는 한 번만 반영 | `InboxGuard` ([ADR-0005](../../adr/0005-inbox-dedup.md)). 재고는 버전 비교도 겹쳐 있어 두 번 와도 안전하다 |
| 재고는 덮어쓰기 + 버전 비교, 더하기 금지 | 더하면 중복·순서 뒤바뀜에 값이 틀어진다 |
| 행이 없으면 상태 반영을 건너뛰고 경고 로그 | 정상이면 생기지 않는다. 재구축 중 보관 기간이 지난 경우 등이다 |
| 이 스키마에 쓰는 것은 프로젝터뿐 | 원본은 각 서비스, 여기는 사본이다 |

## 7. 테스트 지도

테스트 클래스 1개, 확인 항목 6개이다. 경로는 `readmodel-projector/src/test/java/com/opstalk/projector/application/ProjectionIntegrationTest`, 실행은 `./gradlew :readmodel-projector:test` 이다.

| 확인하는 것 |
|---|
| 주문 이벤트가 순서대로 상태에 반영된다 |
| **재고 snapshot 이 역순으로 도착해도 최신 버전을 유지한다** |
| 같은 이벤트가 다시 와도 한 번만 반영된다 |
| 보류 사유가 남고 재처리 요청이면 지워진다. 시간 초과 취소는 `TIMEOUT`, 운영자 취소는 `CANCELLED` 이다 |
| 품목명은 입고 이벤트가 채우고, 비어 있으면 주문 등록 이벤트가 채운다 |
| Kafka 로 받은 이벤트가 실제로 반영된다 (Testcontainers) |

## 8. 고칠 때 어디를 보나

하고 싶은 일 3가지이다.

| 하고 싶은 일 | 손댈 곳 |
|---|---|
| 조회 테이블에 열 추가 | `V2__…sql` 마이그레이션 → 리포지토리 SQL → 프로젝션 → 재구축 |
| 새 주문 이벤트 반영 | `OrderProjection.apply` 의 switch |
| 새 조회 화면 | 에이전트 `ReadModelQueries` + `ViewController` (에이전트 모듈) |

## 더 보기

[09 readModel](../../09-readmodel.md) · [04 6장 구독 매트릭스](../../04-event-contract.md) · [주문](order.md) · [알림](notification.md) · [프론트](frontend.md) · [전체 안내서](../README.md)
