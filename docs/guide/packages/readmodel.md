# readmodel-projector 패키지

> readModel 프로젝터의 패키지 2개와 파일 6개가 각각 무슨 일을 하는지 정리한 문서이다. 파일을 열었을 때 찾아보는 사전 역할을 하며, 흐름과 규칙은 [readModel 안내서](../services/readmodel.md)가 맡는다.
>
> 경로 기준: `readmodel-projector/src/main/java/com/opstalk/projector/` · 파일 6개 · 담당 사람 1

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 이 모듈은 무엇을 쓰는가? | `readmodel.order_status` 와 `readmodel.stock_snapshot` 두 표만 쓴다 | 0장 전체 그림 |
| 재고 이벤트가 순서를 바꿔 오면 어떻게 되는가? | `stockVersion` 이 더 클 때만 덮어써서 옛 값이 새 값을 덮지 않는다 | 1장, 2장 |
| 같은 이벤트가 두 번 오면 어떻게 되는가? | 수신 기록(inbox)으로 걸러 한 번만 반영한다 | 1장 |
| readModel 을 읽는 코드는 어디 있는가? | 이 모듈이 아니라 에이전트 모듈의 `readmodel/` 패키지에 있다 | 3장 |

### 핵심 규칙

이 모듈의 파일은 아래 규칙 두 가지를 지킨다.

**1. 재고 현황은 버전이 더 큰 이벤트로만 덮어쓴다.**

재고 이벤트는 키(orderId, sku)가 섞여 있어 도착 순서가 바뀔 수 있다. 그래서 `StockSnapshotRepository.upsertIfNewer` 는 `stock_version` 이 더 클 때만 갱신한다. 이 조건이 없으면 늦게 도착한 옛 이벤트가 최신 재고를 덮어쓴다.

**2. 주문 현황은 받은 순서대로 덮어쓴다.**

주문 이벤트는 키(orderId)가 같아 순서대로 온다. 그래서 버전 비교 없이 상태를 덮어쓴다.

### 전체 그림

파일이 6개뿐이라 그림 없이 흐름도로 본다. 경로는 두 가지이다.

```
[주문 이벤트]  order-events ─▶ ReadModelEventListener ─▶ OrderProjection ─▶ OrderStatusRepository   → readmodel.order_status
[재고 이벤트]  stock-events ─▶ ReadModelEventListener ─▶ StockProjection ─▶ StockSnapshotRepository → readmodel.stock_snapshot
```

| 패키지 | 하는 일 | 하지 않는 일 | 의존하는 곳 (`import`) |
|---|---|---|---|
| `application` | 이벤트를 받아 어느 표에 어떻게 반영할지 정한다 | SQL 작성 | `infra`, `common.event`·`inbox`·`trace` |
| `infra` | readModel 표에 SQL 로 쓴다 | 이벤트 해석 | `common.event`(enum) |

> 업무 API 와 엔티티가 없어서 `api` 와 `domain` 패키지가 없다. 계층 규칙은 [패키지 안내서 2장](README.md#2-서비스-안의-계층-규칙)과 같다.

## 1. `application/` — 이벤트를 받아 표를 갱신

파일 3개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`ReadModelEventListener`](../../../readmodel-projector/src/main/java/com/opstalk/projector/application/ReadModelEventListener.java) | Kafka 리스너 | `order-events`·`stock-events` 를 모두 구독한다 (그룹 `readmodel-projector`). 봉투를 풀고 토픽별로 두 projection 에 나눠 넘기기만 한다 |
| [`OrderProjection`](../../../readmodel-projector/src/main/java/com/opstalk/projector/application/OrderProjection.java) | Service | 주문 이벤트를 `readmodel.order_status` 에 반영한다 |
| [`StockProjection`](../../../readmodel-projector/src/main/java/com/opstalk/projector/application/StockProjection.java) | Service | 재고 이벤트를 `readmodel.stock_snapshot` 에 반영한다 |

두 projection 은 모두 수신 기록(inbox)으로 시작하고, 처리 중 예외가 나면 공통 에러 핸들러가 1초 간격으로 3번 다시 시도한다. 이벤트별로 하는 일은 아래와 같다.

| 이벤트 | 받는 곳 | 하는 일 |
|---|---|---|
| `OrderCreated` | `OrderProjection` | 주문 행을 추가한다. 재고 현황에 품명이 비어 있으면 주문의 품명으로 채운다 |
| `OrderConfirmed`, `OrderStockShort`, `OrderRetryRequested`, `OrderShipped`, `OrderCancelled` | `OrderProjection` | 주문 행의 상태를 덮어쓴다 |
| `StockReserved`, `StockReleased`, `StockShipped`, `StockReceived` (`snapshot` 이 있는 4종) | `StockProjection` | `stockVersion` 이 더 크면 재고 행을 덮어쓴다 |
| `StockReserveFailed` (수량이 바뀌지 않아 `snapshot` 이 없다) | `StockProjection` | 아무것도 하지 않는다 |

**상태를 덮어쓸 주문 행이 없으면 건너뛰고 경고 로그만 남긴다.** 같은 주문의 이벤트는 순서대로 오므로 정상이라면 생기지 않는다.

## 2. `infra/` — readModel 쓰기 (SQL)

파일 2개이다. JPA 엔티티 없이 `JdbcTemplate` 으로 쓴다. 조건부 갱신을 SQL 한 문장으로 하기 위해서이다.

| 파일 | 종류 | 메서드 | 하는 일 |
|---|---|---|---|
| [`OrderStatusRepository`](../../../readmodel-projector/src/main/java/com/opstalk/projector/infra/OrderStatusRepository.java) | Repository | `insertPending` | 주문 행 추가. 이미 있으면 아무것도 하지 않는다 (`ON CONFLICT DO NOTHING`) |
| | | `updateStatus` | 상태 덮어쓰기 |
| [`StockSnapshotRepository`](../../../readmodel-projector/src/main/java/com/opstalk/projector/infra/StockSnapshotRepository.java) | Repository | `upsertIfNewer` | 버전이 더 클 때만 갱신 |
| | | `fillProductNameIfMissing` | 품명이 빈 행을 채운다. `OrderProjection` 이 부른다 |

> `upsertIfNewer` 의 SQL 은 [readModel 안내서](../services/readmodel.md)에 있다.

## 3. 진입점

파일 1개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`ReadmodelProjectorApplication`](../../../readmodel-projector/src/main/java/com/opstalk/projector/ReadmodelProjectorApplication.java) | class | Spring Boot 진입점. 업무 API 는 없고 Kafka 컨슈머로 동작한다 |

> readModel 을 **읽는** 코드는 이 모듈이 아니라 에이전트 모듈의 `readmodel/` 패키지에 있다. 표 정의의 원본은 [09 readModel](../../09-readmodel.md)이다.

## 더 보기

[readModel 안내서](../services/readmodel.md) · [패키지 안내서](README.md) · [09 readModel](../../09-readmodel.md)
