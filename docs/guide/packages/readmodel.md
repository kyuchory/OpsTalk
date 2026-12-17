# readmodel-projector 패키지

> readModel 프로젝터의 모든 패키지와 파일입니다. 흐름과 규칙은 [readModel 안내서](../services/readmodel.md)에 있습니다.
>
> 경로 기준: `readmodel-projector/src/main/java/com/opstalk/projector/` · 파일 6개 · 담당 사람 1

## 1. 한눈에

파일이 6개뿐이라 그림 없이 표로 봅니다. API·엔티티가 없어 `application` 과 `infra` 두 패키지만 있습니다.

```
ReadModelEventListener ─┬─► OrderProjection ──► OrderStatusRepository   → readmodel.order_status
  (application)         └─► StockProjection ──► StockSnapshotRepository → readmodel.stock_snapshot
                              (application)        (infra, JdbcTemplate)
```

| 패키지 | 의존하는 곳 (`import`) |
|---|---|
| `application` | `infra`, `common.event`·`inbox`·`trace` |
| `infra` | `common.event`(enum) |

## 2. `application/` — 이벤트를 받아 표를 갱신

| 파일 | 종류 | 설명 |
|---|---|---|
| [`ReadModelEventListener`](../../../readmodel-projector/src/main/java/com/opstalk/projector/application/ReadModelEventListener.java) | Kafka 리스너 | `order-events`·`stock-events` 를 모두 구독(그룹 `readmodel-projector`). 봉투를 풀고 토픽별로 두 projection 에 나눠 넘기기만 함. 실패하면 공통 에러 핸들러가 1초 간격 3번 재시도 |
| [`OrderProjection`](../../../readmodel-projector/src/main/java/com/opstalk/projector/application/OrderProjection.java) | Service | 주문 이벤트 → `readmodel.order_status`. inbox 로 중복을 거른 뒤 `OrderCreated` 는 행 추가(+ 재고 현황에 품명이 비어 있으면 채움), 나머지는 상태 덮어쓰기 |
| [`StockProjection`](../../../readmodel-projector/src/main/java/com/opstalk/projector/application/StockProjection.java) | Service | 재고 이벤트 → `readmodel.stock_snapshot`. inbox 로 중복을 거른 뒤, 이벤트의 `stockVersion` 이 더 클 때만 덮어씀 |

## 3. `infra/` — readModel 쓰기 (SQL)

JPA 엔티티 없이 `JdbcTemplate` 으로 씁니다. 조건부 갱신을 SQL 한 문장으로 하기 위해서입니다.

| 파일 | 종류 | 설명 |
|---|---|---|
| [`OrderStatusRepository`](../../../readmodel-projector/src/main/java/com/opstalk/projector/infra/OrderStatusRepository.java) | Repository | `insertPending`, `updateStatus`. 주문 이벤트는 키(orderId)가 같아 순서대로 오므로 받은 순서대로 덮어씀 |
| [`StockSnapshotRepository`](../../../readmodel-projector/src/main/java/com/opstalk/projector/infra/StockSnapshotRepository.java) | Repository | `upsertIfNewer`(버전이 더 클 때만 갱신, SQL 은 [readModel 안내서](../services/readmodel.md)), `fillProductNameIfMissing`(주문 이벤트의 품명으로 빈 행 채우기, `OrderProjection` 이 부름) |

## 4. 진입점

| 파일 | 종류 | 설명 |
|---|---|---|
| [`ReadmodelProjectorApplication`](../../../readmodel-projector/src/main/java/com/opstalk/projector/ReadmodelProjectorApplication.java) | class | Spring Boot 진입점. 업무 API 는 없고 Kafka 컨슈머로 동작 |

readModel 을 **읽는** 코드는 이 모듈이 아니라 에이전트 모듈의 `readmodel/` 패키지에 있습니다.

## 더 보기

[readModel 안내서](../services/readmodel.md) · [패키지 안내서](README.md) · [09 readModel](../../09-readmodel.md)
