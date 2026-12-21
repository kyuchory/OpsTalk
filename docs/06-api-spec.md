# 06. API 명세

> v0.2.1

## 1. 공통

### 1.1 경로

외부(화면·시뮬레이터)는 Gateway(`:8080`)의 `/api/**`로만 호출합니다. Gateway는 `/api` 접두어를 떼고 서비스로 넘깁니다.

| Gateway 경로 | 대상 서비스 | 서비스 내부 경로 |
|---|---|---|
| `/api/auth/**` | Gateway 자체 | - |
| `/api/orders/**`, `/api/customers/**` | 주문 `:8081` | `/orders/**`, `/customers/**` |
| `/api/stocks/**`, `/api/products/**` | 재고 `:8082` | `/stocks/**`, `/products/**` |
| `/api/notifications/**` | 알림 `:8083` | `/notifications/**` |
| `/api/agent/**` | 에이전트 `:8084` | `/agent/**` |
| `/api/simulator/**` | 시뮬레이터 `:8086` | `/simulator/**` |

서비스 간 내부 호출(에이전트 → 주문 등)은 서비스 내부 경로를 직접 부릅니다.

### 1.2 헤더

| 헤더 | 방향 | 필수 | 설명 |
|---|---|---|---|
| `Cookie: ACCESS_TOKEN=...` | 화면 → Gateway | 로그인 외 전부 | JWT (HttpOnly). Gateway가 검증 |
| `X-Operator-Id` | Gateway/서비스 → 서비스 | 내부 | Gateway가 JWT에서 꺼내 설정. **외부에서 들어온 값은 Gateway가 제거** |
| `Idempotency-Key` | 호출자 → 서비스 | 쓰기 API 전부 (표의 🔑) | UUID 또는 `actionId:itemNo`. 최대 100자 |
| `X-Trace-Id` | 양방향 | 없으면 Gateway가 생성 | 응답 헤더에도 실림. 로그·이벤트에 전파 |
| `Last-Event-ID` | 브라우저 → 알림 | SSE 재연결 시 | 마지막으로 받은 알림 id |

### 1.3 에러 응답

```json
{
  "code": "INVALID_ORDER_STATE",
  "message": "주문 1023은(는) SHIPPED 상태라 CANCEL 할 수 없습니다.",
  "traceId": "a1b2c3d4e5f6",
  "details": { "orderId": 1023, "currentStatus": "SHIPPED", "action": "CANCEL" }
}
```

| HTTP | code | 상황 |
|---|---|---|
| 400 | `VALIDATION_FAILED` | 요청 값 오류. `details.fields`에 필드별 사유 |
| 400 | `IDEMPOTENCY_KEY_REQUIRED` | 쓰기 API에 키 없음 |
| 401 | `UNAUTHENTICATED` | 토큰 없음·만료 |
| 401 | `LOGIN_FAILED` | 아이디·비밀번호 불일치 |
| 403 | `FORBIDDEN` | 다른 운영자의 확인 작업에 접근 |
| 404 | `ORDER_NOT_FOUND` / `CUSTOMER_NOT_FOUND` / `PRODUCT_NOT_FOUND` / `ACTION_NOT_FOUND` / `CONVERSATION_NOT_FOUND` | 대상 없음 |
| 404 | `NOT_FOUND` | 없는 API 주소 (업무 대상이 아니라 경로 자체가 없음) |
| 405 | `METHOD_NOT_ALLOWED` | 주소는 있지만 지원하지 않는 HTTP 메서드 |
| 409 | `INVALID_ORDER_STATE` | 상태 전이 규칙 위반 |
| 409 | `ORDER_BUSY` | 다른 작업이 같은 주문을 처리 중 (주문 잠금 대기 3초 초과, [07](07-concurrency-idempotency.md) 3장). 아무것도 반영되지 않았으므로 같은 `Idempotency-Key`로 다시 보내면 처리됨 |
| 409 | `ACTION_ALREADY_HANDLED` | 이미 확인·거절된 작업 (더블클릭, 동시 확인) |
| 409 | `ACTION_EXPIRED` | 제안 후 5분 경과 |
| 409 | `IDEMPOTENCY_IN_PROGRESS` | 같은 키의 첫 요청이 아직 처리 중 |
| 422 | `IDEMPOTENCY_KEY_REUSED` | 같은 키로 다른 내용의 요청 |
| 502 | `DOWNSTREAM_FAILED` | 에이전트가 호출한 서비스 오류 (항목별 결과에 담김) |
| 503 | `LLM_UNAVAILABLE` | LLM(OpenAI) API 오류 |
| 500 | `INTERNAL_ERROR` | 그 외 |

SSE 스트림(알림·채팅)이 정한 시간이 지나 닫히는 것은 오류가 아닙니다. 에러 본문 없이 스트림만 끝나고 서버 로그에도 오류로 남지 않습니다(`GlobalExceptionHandler`). 알림은 브라우저가 다시 연결합니다.

### 1.4 목록 응답

```json
{ "content": [ ... ], "page": 0, "size": 20, "totalElements": 57 }
```
쿼리: `page`(0부터), `size`(기본 20, 최대 100)

### 1.5 시간·숫자

- 시간: ISO-8601 UTC (`2026-12-03T05:05:11.123Z`). 화면에서 KST로 변환
- 수량: 정수, 1 이상

---

## 2. 인증 (Gateway)

### POST `/api/auth/login`
```json
// 요청
{ "username": "operator1", "password": "****" }
// 200 + Set-Cookie: ACCESS_TOKEN=<jwt>; HttpOnly; Path=/; SameSite=Lax; Max-Age=28800
{ "operatorId": 1, "name": "김운영" }
```
계정은 `gateway/application.yml`의 `auth.operators` 목록(비밀번호는 BCrypt 해시)에서 확인합니다.

### POST `/api/auth/logout` → 204 (쿠키 만료)
### GET `/api/auth/me` → 200 `{ "operatorId": 1, "name": "김운영" }`

- 로그인 실패는 아이디가 없든 비밀번호가 틀리든 같은 401 `LOGIN_FAILED` 입니다. 빈 값은 400 `VALIDATION_FAILED`.
- 로그인 없이 부를 수 있는 경로: `/api/auth/login`, `/api/auth/logout`, `/api/health`. 나머지는 쿠키가 없거나 토큰이 틀리면(위조·만료) 401 `UNAUTHENTICATED`.
- Gateway 는 토큰이 든 `Cookie` 헤더를 서비스로 넘기지 않습니다. 서비스는 `X-Operator-Id` 만 봅니다.
- 대상 서비스가 꺼져 연결할 수 없으면 Gateway 가 503 + `INTERNAL_ERROR` 형식으로 응답합니다.

---

## 3. 주문 서비스

### POST `/orders` 🔑 — 주문 등록
```json
// 요청
{
  "customerId": 1,
  "sku": "A-100",
  "productName": "무선 바코드 스캐너",   // 호출자가 재고 API로 확인한 품명 (스냅샷)
  "quantity": 30,
  "channel": "MANUAL"                  // MANUAL | EXTERNAL
}
// 202 Accepted  (예약 결과는 이벤트로 나중에 결정)
{ "orderId": 1023, "status": "PENDING", "createdAt": "2026-12-03T05:05:11Z" }
```
- 404 `CUSTOMER_NOT_FOUND`, 401 `UNAUTHENTICATED`(`channel=MANUAL`인데 `X-Operator-Id` 없음 — 등록자 `created_by` 기록). `EXTERNAL`(시뮬레이터 직접 호출)은 헤더 없이 받고 `created_by`·이벤트 `operatorId`가 null
- 품목 존재 여부는 검사하지 않습니다. 없는 품목이면 재고 서비스가 `UNKNOWN_SKU`로 실패시켜 STOCK_SHORT가 됩니다.

### GET `/orders/{orderId}`
```json
{
  "orderId": 1023, "customerId": 1, "customerName": "OO상사",
  "sku": "A-100", "productName": "무선 바코드 스캐너", "quantity": 30,
  "status": "STOCK_SHORT", "shortReason": "INSUFFICIENT", "retryCount": 0,
  "channel": "MANUAL", "createdBy": 1,
  "createdAt": "...", "updatedAt": "..."
}
```

### GET `/orders` — 원본 목록·다건 조회
쿼리: `ids=1023,1024` | `status` | `sku` | `customerId` | `page`, `size`
- 에이전트가 제안 직전 대상 주문의 **원본 상태**를 확인할 때 `ids`로 씁니다.
- 넓은 목록·집계는 readModel 조회 API(8장)를 씁니다.

### POST `/orders/{orderId}/retry` 🔑 — 재처리 (STOCK_SHORT → PENDING)
```json
// 202
{ "orderId": 1023, "status": "PENDING", "retryCount": 1 }
```
409 `INVALID_ORDER_STATE` (STOCK_SHORT 아님)

### POST `/orders/{orderId}/ship` 🔑 — 출고 (CONFIRMED → SHIPPED)
```json
// 200
{ "orderId": 1023, "status": "SHIPPED" }
```

### POST `/orders/{orderId}/cancel` 🔑 — 취소 (PENDING·STOCK_SHORT·CONFIRMED → CANCELLED)
```json
// 요청 (선택)
{ "memo": "거래처 요청" }
// 200
{ "orderId": 1023, "status": "CANCELLED", "previousStatus": "CONFIRMED" }
```
- 400 `VALIDATION_FAILED`(memo 200자 초과). 메모는 저장 컬럼이 없어 로그에만 남습니다.

출고·취소·재처리 공통: 주문을 잠그고(최대 3초, [07](07-concurrency-idempotency.md) 3장) 처리합니다. 404 `ORDER_NOT_FOUND`, 401 `UNAUTHENTICATED`(`X-Operator-Id` 없음), 409 `ORDER_BUSY`(다른 작업이 같은 주문을 처리 중. 같은 키로 다시 보내면 처리됨).

### GET `/customers?name=OO` — 거래처 검색 (부분 일치)
```json
[ { "customerId": 1, "name": "OO상사", "grade": "PRIORITY" } ]
```

### GET `/customers/{customerId}`

---

## 4. 재고 서비스

### GET `/stocks/{sku}` — 단건 원본
```json
{ "sku": "A-100", "productName": "무선 바코드 스캐너",
  "onHand": 70, "reserved": 20, "available": 50, "updatedAt": "..." }
```
404 `PRODUCT_NOT_FOUND`

### GET `/stocks?skus=A-100,B-200` — 다건 원본
단건과 같은 항목의 배열, sku 순. 없는 sku는 빠짐. `skus` 없음·100개 초과 → 400

### GET `/products?q=스캐너` — 품목 검색 (sku 또는 이름 부분 일치, 대소문자 무시, 최대 20개)
```json
[ { "sku": "A-100", "name": "무선 바코드 스캐너" } ]
```

### POST `/stocks/{sku}/receipts` 🔑 — 입고
```json
// 요청
{ "quantity": 50, "memo": "12/3 오전 입고" }
// 201
{ "receiptId": 12, "sku": "A-100", "quantity": 50,
  "snapshot": { "onHand": 70, "reserved": 20, "available": 50 } }
```
404 `PRODUCT_NOT_FOUND`, 400 `VALIDATION_FAILED`(quantity ≤ 0, memo 200자 초과), 401 `UNAUTHENTICATED`(`X-Operator-Id` 없음 — 입고자 `received_by` 기록)
같은 키 재요청 → 처음 201 응답 그대로 + `Idempotent-Replayed: true`

### GET `/stocks/{sku}/receipts` — 입고 이력 (목록 응답, 최신순)
```json
{ "content": [ { "receiptId": 12, "sku": "A-100", "quantity": 50, "receivedBy": 1,
                 "memo": "12/3 오전 입고", "receivedAt": "..." } ],
  "page": 0, "size": 20, "totalElements": 3 }
```
`receivedBy` 0 = 시스템(초기 재고 시드). 404 `PRODUCT_NOT_FOUND`

---

## 5. 알림 서비스

### GET `/notifications/stream` — SSE
- 응답 `Content-Type: text/event-stream`, 30분 후 서버가 종료 → 브라우저 자동 재연결
- 알림 서비스가 종료될 때도 열린 연결을 먼저 닫습니다(종료가 늦어지지 않게). 서버가 다시 뜨면 브라우저가 재연결합니다.
- 재연결 시 `Last-Event-ID` 이후 알림을 먼저 보냅니다.
- 25초마다 하트비트 주석(`: ping`)을 보내 프록시 타임아웃을 막습니다.

```
id: 381
event: notification
data: {"id":381,"level":"SUCCESS","eventType":"OrderConfirmed","orderId":1023,"sku":"A-100","message":"OO상사 주문 1023 (A-100 30개) 확정","createdAt":"..."}

: ping
```

| eventType | level | 문구 예 |
|---|---|---|
| OrderConfirmed | SUCCESS | OO상사 주문 1023 (A-100 30개) 확정 |
| OrderStockShort | WARN | OO상사 주문 1023 재고 부족으로 보류 (가용 3개) / 없는 품목(UNKNOWN_SKU): OO상사 주문 1023 등록되지 않은 품목(Z-999)으로 보류 |
| OrderCancelled | INFO | 주문 1023 취소 / 주문 1023 처리 시간 초과로 취소 |
| OrderShipped | SUCCESS | 주문 1023 출고 완료 |
| OrderRetryRequested | INFO | 주문 1023 재처리 요청 |
| StockReceived | INFO | A-100 50개 입고 (가용 50) |

### GET `/notifications?afterId=380&limit=50` — 놓친 알림 조회 (화면 최초 진입용)
- `afterId`보다 큰 알림 중 **최신 `limit`개**(기본 50, 최대 100)를 id 오름차순 배열로 → 200 `[ {SSE data 와 같은 모양}, ... ]`. 최초 진입(`afterId=0`)은 가장 오래된 것이 아니라 최근 알림이 옵니다.
- SSE 재연결 재전송도 같은 규칙(최신 100개)입니다. 그보다 많이 놓쳤으면 오래된 것은 빠집니다.

---

## 6. 에이전트 서비스

### POST `/agent/conversations` — 대화 시작
```json
// 201
{ "conversationId": "6b1f...", "createdAt": "..." }
```

### GET `/agent/conversations` — 내 대화 목록 (목록 응답)
```json
{ "content": [ { "conversationId": "6b1f...", "title": "A-100 몇 개야?", "createdAt": "...", "updatedAt": "..." } ],
  "page": 0, "size": 20, "totalElements": 3 }
```
`title` 은 첫 질문 앞 30자(질문 전이면 null), 최근 질문 순. 다른 운영자의 대화는 보이지 않고, 주소로 열면 404 `CONVERSATION_NOT_FOUND`.

### GET `/agent/conversations/{id}/messages` — 대화 기록 (새로고침 시 화면 복원)
```json
[
  { "id": 10, "role": "USER", "text": "A-100 몇 개야?" },
  { "id": 11, "role": "ASSISTANT", "text": "현재 가용 50개입니다...", "action": null },
  { "id": 14, "role": "ASSISTANT", "text": "아래 2건을 재처리할까요?", "action": { /* 확인 카드 */ } }
]
```
- `action` 은 제안 당시가 아니라 카드의 **지금 상태**(확인 후면 `DONE`·`PARTIAL` 과 항목 결과, 5분 지나면 `EXPIRED`)입니다. 카드가 없는 메시지는 `null`.

### POST `/agent/conversations/{id}/messages` — 질문 보내기 (SSE 스트리밍 응답)
```json
// 요청
{ "text": "A-100 50개 들어왔어", "clientMessageId": "c-1733200000-1" }
```
`clientMessageId`가 같은 요청이 다시 오면 새로 처리하지 않습니다(전송 버튼 연타 방지).

- 스트림을 열기 전 오류는 **일반 JSON 에러**: 400 `VALIDATION_FAILED`(text 비었음·2000자 초과, clientMessageId 64자 초과), 404 `CONVERSATION_NOT_FOUND`, 409 `IDEMPOTENCY_IN_PROGRESS`(같은 clientMessageId 를 이미 받음). `Accept: text/event-stream` 으로 보내도 에러는 JSON 입니다.
- 답변 중 실패(LLM 오류·콘텐츠 정책 차단)는 SSE `error` 이벤트(`LLM_UNAVAILABLE`). 이때 질문은 기록에 남지 않으므로 같은 clientMessageId 로 다시 보낼 수 있습니다.

응답 `text/event-stream`:

| event | data | 화면 동작 |
|---|---|---|
| `token` | `{"text":"현재 "}` | 답변에 이어 붙이기 |
| `tool` | `{"name":"get_stock","phase":"start","label":"재고 조회 중"}` | 진행 표시 |
| `tool` | `{"name":"get_stock","phase":"end"}` | 진행 표시 제거 |
| `action` | 확인 카드 JSON (아래) | 카드 렌더링 |
| `done` | `{"messageId":14}` | 입력창 활성화 |
| `error` | `{"code":"LLM_UNAVAILABLE","message":"..."}` | 오류 표시 |

#### 확인 카드 JSON (화면·서버 공통 계약)
```json
{
  "actionId": "9c2e...",
  "actionType": "RETRY",
  "preview": "보류 주문 2건을 재처리할까요?",
  "status": "PROPOSED",
  "expiresAt": "2026-12-03T05:10:11Z",
  "items": [
    { "itemNo": 1, "displayText": "OO상사 · 주문 1023 · A-100 30개", "warning": null, "selected": true, "status": "WAITING" },
    { "itemNo": 2, "displayText": "△△유통 · 주문 1024 · A-100 20개", "warning": "가용 50개 중 마지막 20개", "selected": true, "status": "WAITING" }
  ],
  "basis": [ { "source": "재고 부족 처리 기준", "section": "3. 재처리 우선순위" } ]
}
```

### GET `/agent/actions/{actionId}` — 카드 최신 상태
위 확인 카드 JSON. 실행 후에는 항목에 `resultRef`·`errorCode`·`errorMessage` 가 채워집니다.
- 404 `ACTION_NOT_FOUND`, 403 `FORBIDDEN`(다른 운영자의 카드), 401 `UNAUTHENTICATED`(`X-Operator-Id` 없음 — 아래 쓰기 API 도 같음)

### POST `/agent/actions/{actionId}/confirm` 🔑 — 확인 후 실행
```json
// 요청: 체크된 항목만 (생략하면 selected=true 전부)
{ "selectedItemNos": [1, 2] }
// 200
{
  "actionId": "9c2e...", "status": "PARTIAL",
  "items": [
    { "itemNo": 1, "status": "DONE",   "resultRef": "1023" },
    { "itemNo": 2, "status": "FAILED", "errorCode": "INVALID_ORDER_STATE",
      "errorMessage": "주문 1024는 이미 CANCELLED 상태입니다." },
    { "itemNo": 3, "status": "SKIPPED" }
  ]
}
```
- `items` 에는 체크 해제한 항목(`SKIPPED`)까지 카드의 모든 항목이 itemNo 순으로 들어갑니다.
- 최종 상태: 선택 항목 전부 성공 `DONE` / 일부 성공 `PARTIAL` / 전부 실패 `FAILED`
- 항목 실패 `errorCode`: 서비스가 4xx 로 거절하면 그 코드 그대로(`INVALID_ORDER_STATE`, `ORDER_BUSY` 등), 연결 실패·타임아웃·5xx 는 `DOWNSTREAM_FAILED`
- 403 `FORBIDDEN`, 409 `ACTION_ALREADY_HANDLED`(이미 확인·거절·실행 중. 동시에 두 번 확인하면 늦은 쪽), 409 `ACTION_EXPIRED`(작업은 `EXPIRED` 로 남음), 400 `VALIDATION_FAILED`(`selectedItemNos` 가 비었거나 카드에 없는 번호)
- 같은 `Idempotency-Key` 로 다시 보내면 실행하지 않고 처음 200 응답 + `Idempotent-Replayed: true`
- 확인 결과는 "요청 접수"까지입니다. 재처리 후 확정 여부는 SSE 알림으로 옵니다.
- **`followUp`** (입고 작업만, 있을 때만): 입고로 처리할 수 있는 보류 주문이 있으면 재처리 확인 카드를 함께 돌려줍니다([08](08-agent-ai.md) 7.3). 없거나 만들지 못하면 필드가 빠지고, 이 때문에 확인이 실패하지는 않습니다. 같은 키로 다시 보내면 처음 응답의 `followUp` 그대로(카드를 다시 만들지 않음). 실패 재시도(`retry-failed`) 응답에도 같은 규칙.
  ```json
  "followUp": { "message": "입고로 보류 주문 2건을 처리할 수 있습니다. 재처리할까요?", "action": { /* 확인 카드 JSON, status PROPOSED */ } }
  ```

### POST `/agent/actions/{actionId}/reject` 🔑 → 200 `{ "status": "REJECTED" }`
- 403 `FORBIDDEN`, 409 `ACTION_ALREADY_HANDLED`(PROPOSED 아님), 409 `ACTION_EXPIRED`

### POST `/agent/actions/{actionId}/retry-failed` 🔑 — 실패 항목만 다시 실행 → confirm과 같은 응답
- `PARTIAL`·`FAILED` 작업의 `FAILED` 항목만 처음과 같은 멱등성 키로 다시 실행. 성공 항목은 다시 부르지 않음. 확인 시간(5분) 검사는 하지 않음 (이미 확인한 작업)
- 403 `FORBIDDEN`, 409 `ACTION_ALREADY_HANDLED`(그 밖의 상태)

### readModel 조회 (현황 화면용, 에이전트 도구와 같은 쿼리)

| 경로 | 쿼리 | 설명 |
|---|---|---|
| GET `/agent/views/stocks` | `availableBelow` | 품목별 재고 현황 (stock_snapshot) |
| GET `/agent/views/orders` | `status`, `sku`, `customer`, `page`, `size` | 주문 현황 (order_status) |
| GET `/agent/views/stock-short-summary` | - | 품목별 보류 주문 수·수량 + 가용재고 |

```json
// GET /agent/views/stocks — 배열, 가용 적은 순. productName 은 주문 이벤트로 채우므로 주문이 없던 품목은 null
[ { "sku": "B-200", "productName": "열전사 라벨 프린터", "onHand": 10, "reserved": 7, "available": 3, "updatedAt": "..." } ]

// GET /agent/views/orders — 목록 응답, 최근 접수 순. customer 는 거래처 이름 부분 일치
{ "content": [ { "orderId": 1023, "customerId": 1, "customerName": "OO상사", "customerGrade": "PRIORITY",
                 "sku": "A-100", "productName": "무선 바코드 스캐너", "quantity": 30,
                 "status": "STOCK_SHORT", "shortReason": "INSUFFICIENT", "createdAt": "...", "updatedAt": "..." } ],
  "page": 0, "size": 20, "totalElements": 1 }

// GET /agent/views/stock-short-summary — 배열, 보류 수량 많은 순. available 은 재고 현황에 없는 품목이면 null
[ { "sku": "A-100", "productName": "무선 바코드 스캐너", "shortOrders": 2, "shortQuantity": 50, "available": 10 } ]
```
- `status` 가 주문 상태 값이 아니면 400 `VALIDATION_FAILED`. 값은 원본보다 0.5~2초 늦을 수 있습니다(09 7장).

### 정책 문서 관리 (RAG 적재)

| 경로 | 설명 |
|---|---|
| GET `/agent/policies` | 문서 목록 (docId 순, `contentMd` 는 null) |
| GET `/agent/policies/{docId}` | 문서 하나 (본문 포함, 정책 화면 편집용). 없으면 404 `NOT_FOUND` |
| PUT `/agent/policies/{docId}` 🔑 | `{ "title": "...", "contentMd": "..." }` 등록·수정 → 기존 조각 삭제 후 재적재 |
| DELETE `/agent/policies/{docId}` | 문서와 조각 삭제 → 204. 없는 문서여도 204 |

```json
// GET /agent/policies/{docId}, PUT 응답(contentMd 는 null)
{ "docId": "policy-01", "title": "재고 부족 처리 기준", "contentMd": "# 재고 부족 처리 기준\n\n## 1. 보류\n...",
  "chunkCount": 4, "updatedAt": "..." }
```
- docId 는 소문자·숫자·하이픈 1~50자(예: `policy-01`), title 200자, contentMd 2만 자까지. 어기면 400 `VALIDATION_FAILED`
- PUT·DELETE 는 운영자만(`X-Operator-Id` 없으면 401). 임베딩(OpenAI) 실패 → 503 `LLM_UNAVAILABLE`, 기존 문서는 그대로

---

## 7. 시뮬레이터

### POST `/simulator/bursts`
```json
// 요청
{ "count": 20, "skus": ["A-100", "B-200"], "intervalMs": 300 }
// 202
{ "burstId": "b-01", "count": 20 }
```
지정 간격으로 무작위 거래처·수량(1~20)의 주문을 `channel=EXTERNAL`로 등록합니다. 주문마다 새 `Idempotency-Key`를 씁니다.

- 검증: `count` 1~500, `skus` 1~20개(각 50자, 빈 값 불가), `intervalMs` 0~10000. 어기면 400 `VALIDATION_FAILED`
- 시작 전에 거래처 전체(`GET /customers`)와 품목 이름(`GET /stocks?skus=`)을 조회합니다. 실패하거나 거래처가 없으면 502 `DOWNSTREAM_FAILED`이고 주문은 보내지 않습니다.
- 재고에 없는 품목 코드는 품목 코드를 이름으로 보냅니다 → 주문 서비스가 `UNKNOWN_SKU` 보류로 처리(시연용)
- 시작 요청의 traceId 를 모든 주문 요청에 이어 붙입니다.

### GET `/simulator/bursts/{burstId}` → `{ "requested": 20, "sent": 12, "failed": 0 }`
`sent` 등록 성공, `failed` 등록 실패(주문 서비스 4xx·5xx·연결 실패). `sent + failed = requested` 이면 끝. 진행 기록은 메모리에만 두며(재시작하면 사라짐) 최근 100건까지, 없으면 404 `NOT_FOUND`.
