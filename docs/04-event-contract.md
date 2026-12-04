# 04. 이벤트 계약

> v0.5.0 · 구현 위치: `common/event` (봉투·상수·`EnvelopeReader`), `common/event/payload` (페이로드 record 11개), `common/event/type` (계약 enum)

이 문서는 서비스 사이의 **계약**입니다. 바꿀 때는 발행 측과 구독 측 담당자가 함께 리뷰합니다.

## 1. 토픽

| 토픽 | 파티션 | 메시지 키 | 발행 | 보관 |
|---|---|---|---|---|
| `order-events` | 3 | `orderId` | 주문 서비스 | 7일 |
| `stock-events` | 3 | 주문 관련 = `orderId`, 입고 = `sku` | 재고 서비스 | 7일 |

- **같은 키 = 같은 파티션 = 순서 보장.** 같은 주문의 Created → Cancelled → Shipped는 반드시 이 순서로 소비됩니다.
- 서로 다른 토픽 사이(order-events와 stock-events)에는 순서 보장이 없습니다.
- 재고 수치는 키가 섞이므로(주문ID, sku) 순서가 뒤바뀔 수 있습니다. 그래서 재고 이벤트에는 `stockVersion`을 실어 보냅니다.

## 2. 봉투 (Envelope)

모든 이벤트는 같은 봉투에 담아 **JSON 문자열**로 보냅니다.

```json
{
  "eventId": "0f8c2b1e-5a7d-4c3e-9b21-6d4e5f7a8b90",
  "eventType": "OrderCreated",
  "schemaVersion": 1,
  "occurredAt": "2026-12-03T14:05:11.123Z",
  "aggregateType": "ORDER",
  "aggregateId": "1023",
  "traceId": "a1b2c3d4e5f6",
  "operatorId": 7,
  "payload": { }
}
```

| 필드 | 설명 |
|---|---|
| eventId | UUID. 발행 측이 outbox 저장 시 생성. 수신 측 중복 제거 기준 |
| eventType | 아래 표의 이벤트 이름 |
| schemaVersion | 페이로드 구조 버전. 필드 추가는 그대로, 의미 변경·삭제는 +1 |
| occurredAt | 업무 변경 시각 (UTC, ISO-8601) |
| aggregateType / aggregateId | `ORDER`/주문ID 또는 `STOCK`/sku |
| traceId | 처음 요청의 traceId. 이벤트 연쇄에도 그대로 전달 |
| operatorId | 작업을 실행한 운영자. 시스템 발생(타임아웃, 시뮬레이터)이면 null |

Kafka 레코드 헤더에도 `eventType`, `traceId`를 넣습니다. 본문을 파싱하지 않고 필터링·로그를 할 수 있게 하기 위해서입니다.

```java
// common/event/EventEnvelope.java
public record EventEnvelope(
        UUID eventId,            // 중복 제거 기준
        String eventType,        // "OrderCreated"
        int schemaVersion,       // 1
        Instant occurredAt,      // 업무 변경 시각
        String aggregateType,    // "ORDER" | "STOCK"
        String aggregateId,      // "1023" | "A-100"
        String traceId,          // 요청 추적
        Long operatorId,         // 실행 운영자 (없으면 null)
        JsonNode payload         // 이벤트별 내용 (아래 표)
) {
    // payload를 이벤트별 record로 변환
    public <T> T payloadAs(ObjectMapper om, Class<T> type) {
        return om.convertValue(payload, type);
    }
}
```

### 호환성 규칙

1. **필드 추가는 자유입니다.** 수신 측은 모르는 필드를 무시합니다(`FAIL_ON_UNKNOWN_PROPERTIES = false`).
2. **필드 삭제·이름 변경·의미 변경은 `schemaVersion`을 올립니다.** 수신 측이 새 버전을 처리할 수 있게 된 뒤에 발행 측을 배포합니다.
3. 이벤트 이름은 바꾸지 않습니다. 새 이름의 이벤트를 추가합니다.

## 3. 공통 페이로드 조각

```json
// Snapshot: 재고 변경 직후의 수치 (재고 이벤트에 포함)
"snapshot": { "onHand": 70, "reserved": 20, "available": 50, "stockVersion": 42 }
```

## 4. 주문 이벤트 (`order-events`, 발행: 주문 서비스)

### OrderCreated

```json
{
  "orderId": 1023,
  "customerId": 1, "customerName": "OO상사", "customerGrade": "PRIORITY",
  "sku": "A-100", "productName": "무선 바코드 스캐너",
  "quantity": 30,
  "channel": "MANUAL",
  "createdAt": "2026-12-03T14:05:11.123Z"
}
```

### OrderRetryRequested

```json
{ "orderId": 1023, "sku": "A-100", "quantity": 30, "retryCount": 1 }
```

### OrderConfirmed

```json
{ "orderId": 1023, "customerName": "OO상사", "sku": "A-100", "quantity": 30 }
```

### OrderStockShort

```json
{
  "orderId": 1023, "customerName": "OO상사", "sku": "A-100", "quantity": 30,
  "reason": "INSUFFICIENT",
  "availableAtCheck": 3
}
```

### OrderCancelled

```json
{
  "orderId": 1023, "customerName": "OO상사", "sku": "A-100", "quantity": 30,
  "previousStatus": "CONFIRMED",
  "reason": "OPERATOR"
}
```
`reason`: `OPERATOR`(운영자 취소) | `TIMEOUT`(10분 경과)

### OrderShipped

```json
{ "orderId": 1023, "customerName": "OO상사", "sku": "A-100", "quantity": 30 }
```

## 5. 재고 이벤트 (`stock-events`, 발행: 재고 서비스)

### StockReserved

```json
{ "orderId": 1023, "sku": "A-100", "quantity": 30,
  "snapshot": { "onHand": 70, "reserved": 50, "available": 20, "stockVersion": 43 } }
```

### StockReserveFailed

```json
{ "orderId": 1023, "sku": "A-100", "quantity": 30,
  "reason": "INSUFFICIENT", "available": 3 }
```
`reason`: `INSUFFICIENT`(가용 부족) | `UNKNOWN_SKU`(품목 없음, `available`은 null). 수량이 바뀌지 않았으므로 snapshot이 없습니다.

### StockReleased

```json
{ "orderId": 1023, "sku": "A-100", "quantity": 30,
  "snapshot": { "onHand": 70, "reserved": 20, "available": 50, "stockVersion": 44 } }
```

### StockShipped

```json
{ "orderId": 1023, "sku": "A-100", "quantity": 30,
  "snapshot": { "onHand": 40, "reserved": 20, "available": 20, "stockVersion": 45 } }
```

### StockReceived

```json
{ "receiptId": 12, "sku": "A-100", "productName": "무선 바코드 스캐너", "quantity": 50,
  "snapshot": { "onHand": 70, "reserved": 20, "available": 50, "stockVersion": 42 } }
```

## 6. 발행·구독 매트릭스

| 이벤트 | 재고 | 주문 | 알림 | 프로젝터 |
|---|:-:|:-:|:-:|:-:|
| OrderCreated | ● 예약 | | | ● 주문 행 생성 |
| OrderRetryRequested | ● 예약 | | ○ "재처리 요청" | ● 상태 PENDING |
| OrderConfirmed | | | ● "확정" | ● 상태 |
| OrderStockShort | | | ● "재고 부족 보류" | ● 상태 |
| OrderCancelled | ● 해제(보상) | | ● "취소" | ● 상태 |
| OrderShipped | ● 출고 차감 | | ● "출고" | ● 상태 |
| StockReserved | | ● 확정 | | ● 재고 수치 |
| StockReserveFailed | | ● 보류 | | |
| StockReleased | | | | ● 재고 수치 |
| StockShipped | | | | ● 재고 수치 |
| StockReceived | | | ● "입고" | ● 재고 수치 |

● 필수 ○ 선택

## 7. 컨슈머 그룹

| 서비스 | group.id | 구독 토픽 |
|---|---|---|
| 재고 서비스 | `stock-service` | order-events |
| 주문 서비스 | `order-service` | stock-events |
| 알림 서비스 | `notification-service` | order-events, stock-events |
| 프로젝터 | `readmodel-projector` | order-events, stock-events |

그룹이 다르므로 같은 이벤트를 각 서비스가 독립적으로 모두 받습니다.

## 8. 리스너 작성 규칙

```java
@KafkaListener(topics = Topics.ORDER_EVENTS, groupId = "stock-service")
public void listen(ConsumerRecord<String, String> record) {      // 헤더(eventType, traceId)도 읽을 수 있게 레코드로 받음
    EventEnvelope e = envelopeReader.read(record);               // JSON → 봉투
    try (var ignored = TraceContext.open(e.traceId())) {         // 로그 MDC에 traceId
        switch (e.eventType()) {
            case EventTypes.ORDER_CREATED, EventTypes.ORDER_RETRY_REQUESTED -> reservationService.reserve(e);
            case EventTypes.ORDER_CANCELLED                                 -> reservationService.release(e);
            case EventTypes.ORDER_SHIPPED                                   -> reservationService.ship(e);
            default -> { /* 관심 없는 이벤트: 아무것도 안 하고 커밋 */ }
        }
    }
}
```

1. 리스너는 분기만 하고, **트랜잭션과 중복 검사는 application 서비스 메서드**에서 합니다. ([07](07-concurrency-idempotency.md) 5장)
2. 관심 없는 이벤트는 그냥 넘깁니다. processed_events에 기록하지 않아도 됩니다.
3. 예외가 나면 오프셋을 커밋하지 않고 재시도합니다(1초 간격 3회). 그래도 실패하면 ERROR 로그를 남기고 넘어갑니다. DLQ는 확장 범위입니다.

## 9. 코드와 문서 맞추기

- 이 문서의 4·5장 예시 JSON은 **`common`의 `EventContractTest`가 직접 읽어** 페이로드 record와 필드가 같은지 검사합니다. 한쪽만 바꾸면 빌드가 실패합니다.
- 페이로드의 enum 값(`customerGrade`, `channel`, `reason`, `previousStatus`)은 `common/event/type`의 enum(`CustomerGrade`, `OrderChannel`, `StockShortReason`, `CancelReason`, `OrderStatus`)이 기준입니다. 서비스는 이 enum을 그대로 씁니다.
- 테스트에서는 `EventFixtures`(common testFixtures)로 이 문서 예시와 같은 이벤트를 만듭니다. ([13](13-testing.md) 7.1)
