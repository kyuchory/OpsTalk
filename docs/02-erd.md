# 02. ERD

> v0.2.0 · 원본 SQL: [ddl/](ddl/)

스키마마다 ERD를 따로 그립니다. **스키마 사이에는 FK가 없습니다.** 서로 다른 서비스의 데이터는 ID 값(예: `orders.sku`, `stock_reservation.order_id`)으로만 이어지고, 정합성은 이벤트와 Saga가 맞춥니다.

## 1. 스키마 지도

```mermaid
flowchart LR
  subgraph order_svc
    customer --> orders
  end
  subgraph stock_svc
    product --> stock
    product --> stock_reservation
    product --> stock_receipt
  end
  subgraph readmodel
    order_status
    stock_snapshot
  end
  subgraph notification_svc
    notification
  end
  subgraph agent_svc
    conversation --> message
    conversation --> pending_action --> pending_action_item
    policy_document -.-> vector_store
  end
  orders -. "sku (논리 참조)" .-> product
  stock_reservation -. "order_id (논리 참조)" .-> orders
  orders == 이벤트 ==> order_status
  stock == 이벤트 ==> stock_snapshot
  pending_action_item -. "result_ref (주문 ID 등)" .-> orders
```

- 실선: 같은 스키마 안의 FK
- 점선: 다른 스키마를 값으로만 가리킴 (FK 없음)
- 굵은 선: 이벤트로 복사되는 관계 (readModel)

## 2. order_svc

```mermaid
erDiagram
  customer ||--o{ orders : "주문한다"
  customer {
    bigint customer_id PK
    varchar name UK "OO상사"
    varchar grade "PRIORITY | NORMAL"
    timestamptz created_at
  }
  orders {
    bigint order_id PK
    bigint customer_id FK
    varchar customer_name "스냅샷"
    varchar sku "재고 서비스 품목 (FK 없음)"
    varchar product_name "스냅샷"
    int quantity "> 0"
    varchar status "PENDING..TIMEOUT"
    varchar short_reason "INSUFFICIENT | UNKNOWN_SKU"
    int retry_count
    varchar channel "MANUAL | EXTERNAL"
    bigint created_by "운영자"
    timestamptz pending_since "타임아웃 기준"
    timestamptz created_at
    timestamptz updated_at
  }
  outbox {
    bigserial id PK
    uuid event_id UK
    varchar event_type
    varchar topic
    varchar message_key
    jsonb payload
    timestamptz published_at "NULL=미발행"
  }
  processed_events {
    uuid event_id PK
    varchar event_type
    timestamptz processed_at
  }
  idempotency_record {
    varchar idempotency_key PK
    varchar request_path
    char request_hash
    int response_status
    jsonb response_body
  }
```

| 테이블 | 설명 | 주요 규칙 |
|---|---|---|
| customer | 거래처. `grade`는 재처리 우선순위 정책에 쓰임 | 이름 UNIQUE (AI가 이름으로 찾음) |
| orders | 주문 1건 = 품목 1개 | 상태 전이는 [03](03-domain-state.md). 상태를 바꾸는 모든 경로는 `SELECT ... FOR UPDATE` 후 변경 ([07](07-concurrency-idempotency.md)) |
| outbox | 보낼 이벤트 | 업무 변경과 같은 트랜잭션에서 INSERT |
| processed_events | 처리한 이벤트 | 리스너 트랜잭션 안에서 INSERT |
| idempotency_record | 쓰기 API 응답 기록 | 24시간 후 정리 |

## 3. stock_svc

```mermaid
erDiagram
  product ||--|| stock : "재고 1행"
  product ||--o{ stock_reservation : "예약"
  product ||--o{ stock_receipt : "입고"
  product {
    varchar sku PK "A-100"
    varchar name
  }
  stock {
    varchar sku PK, FK
    int on_hand ">= 0"
    int reserved "0 <= reserved <= on_hand"
    bigint version "변경마다 +1"
    timestamptz updated_at
  }
  stock_reservation {
    bigint order_id PK "주문 서비스 ID"
    varchar sku FK
    int quantity
    varchar status "RESERVED | RELEASED | SHIPPED"
  }
  stock_receipt {
    bigserial receipt_id PK
    varchar sku FK
    int quantity "> 0"
    bigint received_by
    timestamptz received_at
  }
```

| 테이블 | 설명 | 주요 규칙 |
|---|---|---|
| product | 품목 마스터 (시드) | 등록 API 없음 |
| stock | 품목별 수량 | `reserved <= on_hand` CHECK 제약이 초과 예약을 DB 수준에서 막음. 수량 변경은 조건부 UPDATE + `version = version + 1` |
| stock_reservation | 주문별 예약 | 주문당 1행. 해제·출고는 `RESERVED`일 때만. 예약 없이 취소가 먼저 오면 `RELEASED`, 수량 0 행을 남겨 뒤늦은 예약을 막음 |
| stock_receipt | 입고 이력 | on_hand 변경 근거 추적 |

## 4. notification_svc

```mermaid
erDiagram
  notification {
    bigserial id PK "SSE event id"
    uuid event_id UK "원본 이벤트"
    varchar event_type
    varchar level "INFO | SUCCESS | WARN"
    bigint order_id
    varchar sku
    text message
    varchar trace_id
    timestamptz created_at
  }
```

`id`는 SSE의 이벤트 ID로 씁니다. 화면이 재연결하면 브라우저가 `Last-Event-ID`를 보내고, 서버는 그보다 큰 `id`의 알림을 다시 보냅니다.

## 5. agent_svc

```mermaid
erDiagram
  conversation ||--o{ message : ""
  conversation ||--o{ pending_action : ""
  pending_action ||--|{ pending_action_item : "항목 N"
  policy_document ||..o{ vector_store : "metadata.docId"
  conversation {
    uuid conversation_id PK
    bigint operator_id
    varchar title
  }
  message {
    bigserial id PK
    uuid conversation_id FK
    varchar role "USER | ASSISTANT | TOOL | SYSTEM_EVENT"
    jsonb content
    varchar client_message_id UK "전송 연타 방지"
    uuid action_id "이 메시지가 만든 카드"
  }
  pending_action {
    uuid action_id PK
    uuid conversation_id FK
    bigint operator_id
    varchar action_type "ORDER | RECEIVE | RETRY | SHIP | CANCEL"
    text preview
    varchar status "PROPOSED → EXECUTING → DONE/PARTIAL/FAILED"
    int version "낙관적 락"
    timestamptz expires_at
    jsonb basis "정책 근거 (V2)"
  }
  pending_action_item {
    uuid action_id PK, FK
    int item_no PK
    jsonb params
    varchar display_text
    varchar warning
    boolean selected
    varchar status "WAITING | DONE | FAILED | SKIPPED"
    varchar result_ref
    varchar error_code
  }
  policy_document {
    varchar doc_id PK
    varchar title
    text content_md
    int chunk_count
  }
  vector_store {
    uuid id PK
    text content
    json metadata
    vector embedding "1536"
  }
```

## 6. readmodel

```mermaid
erDiagram
  order_status }o..|| stock_snapshot : "sku로 JOIN"
  order_status {
    bigint order_id PK
    bigint customer_id
    varchar customer_name
    varchar customer_grade
    varchar sku
    varchar product_name
    int quantity
    varchar status
    varchar short_reason
    timestamptz created_at
    timestamptz updated_at
  }
  stock_snapshot {
    varchar sku PK
    varchar product_name
    int on_hand
    int reserved
    int available
    bigint stock_version
    timestamptz updated_at
  }
```

## 7. JPA 매핑 메모

| 엔티티 | 주의 |
|---|---|
| `Order` | `@Version` 쓰지 않음 (비관적 락 사용). 리포지토리에 `@Lock(PESSIMISTIC_WRITE) findByIdForUpdate` |
| `Stock` | 수량 변경은 JPA dirty checking이 아니라 `@Modifying` 네이티브 UPDATE ... RETURNING. `version`은 JPA `@Version`이 아님 (이벤트 순서용 수동 증가) |
| `StockReservation` | ID는 `orderId` (직접 할당, `@GeneratedValue` 없음) → `Persistable` 구현해 불필요한 SELECT 방지 |
| `PendingAction` | `@Version Integer version` (낙관적 락). ID 를 직접 만들므로 `Integer`(처음 null)로 둬야 Spring Data 가 새 엔티티로 보고 INSERT. 항목은 `PendingActionItem`(`@EmbeddedId (action_id, item_no)` + `@MapsId`), `params`·`basis` 는 JSONB |
| `outbox`, `processed_events` | **JPA 엔티티 없음.** `common`의 `OutboxAppender`·`OutboxRelay`·`InboxGuard`가 `JdbcTemplate`으로 읽고 씀 (`ON CONFLICT`, `SKIP LOCKED`). 서비스의 JPA 트랜잭션에 그대로 참여하므로 `@EntityScan` 불필요 ([07](07-concurrency-idempotency.md) 6·8장) |
| `IdempotencyRecord` | `common` 모듈에 엔티티로 두고 각 서비스가 `@EntityScan`에 포함 (06 브랜치에서 확정) |
| 시간 컬럼 | 전부 `TIMESTAMPTZ` ↔ `Instant` (또는 `OffsetDateTime`) |
