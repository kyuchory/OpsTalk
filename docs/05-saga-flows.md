# 05. Saga 흐름

> v0.2.0

모든 흐름에서 `[Tx]` 표시는 **하나의 DB 트랜잭션**입니다. 서비스 사이에는 트랜잭션이 없고, 이벤트로 이어집니다. 이벤트 발행은 항상 "업무 변경 + outbox INSERT를 한 트랜잭션 → 릴레이가 Kafka로 전송"입니다. 그림에서는 "outbox → Kafka" 단계를 줄여 `publish`로 표기합니다.

## 1. 주문 등록 → 확정 (정상)

```mermaid
sequenceDiagram
  autonumber
  participant AG as 에이전트
  participant ORD as 주문 서비스
  participant K as Kafka
  participant STK as 재고 서비스
  participant N as 알림
  participant P as 프로젝터

  AG->>ORD: POST /orders (Idempotency-Key)
  Note over ORD: [Tx] orders INSERT (PENDING)<br/>outbox: OrderCreated<br/>idempotency_record
  ORD-->>AG: 202 {orderId, status: PENDING}
  ORD->>K: publish OrderCreated (key=orderId)
  K->>P: OrderCreated → order_status INSERT
  K->>STK: OrderCreated
  Note over STK: [Tx] processed_events INSERT<br/>UPDATE stock SET reserved += q<br/>WHERE on_hand - reserved >= q RETURNING ...<br/>→ 1행: reservation RESERVED<br/>outbox: StockReserved(snapshot)
  STK->>K: publish StockReserved
  K->>P: StockReserved → stock_snapshot 갱신
  K->>ORD: StockReserved
  Note over ORD: [Tx] processed_events INSERT<br/>SELECT order FOR UPDATE<br/>PENDING → CONFIRMED<br/>outbox: OrderConfirmed
  ORD->>K: publish OrderConfirmed
  K->>N: OrderConfirmed → 알림 저장 → SSE
  K->>P: OrderConfirmed → 상태 CONFIRMED
```

## 2. 재고 부족 → 보류

```mermaid
sequenceDiagram
  autonumber
  participant ORD as 주문 서비스
  participant K as Kafka
  participant STK as 재고 서비스
  participant N as 알림

  ORD->>K: OrderCreated (A-100, 30)
  K->>STK: OrderCreated
  Note over STK: [Tx] 조건부 UPDATE → 0행 (가용 3)<br/>예약 행 만들지 않음<br/>outbox: StockReserveFailed(INSUFFICIENT, available=3)
  STK->>K: StockReserveFailed
  K->>ORD: StockReserveFailed
  Note over ORD: [Tx] PENDING → STOCK_SHORT<br/>outbox: OrderStockShort
  ORD->>K: OrderStockShort
  K->>N: "OO상사 주문 1023 재고 부족으로 보류"
```

실패한 단계는 아무것도 바꾸지 않았으므로 **보상이 없습니다.**

## 3. 입고 → 재처리 제안 → 재처리

> 처음 보는 사람용 그림(단계별 코드 시작점 포함): [한눈에 보기 4장](guide/big-picture.md#4-대표-장면을-따라가-보기)

```mermaid
sequenceDiagram
  autonumber
  actor OP as 운영자
  participant AG as 에이전트
  participant STK as 재고 서비스
  participant ORD as 주문 서비스
  participant K as Kafka

  OP->>AG: "A-100 50개 들어왔어"
  AG->>OP: 확인 카드 [입고 A-100 · 50개]
  OP->>AG: [예] POST /actions/{id}/confirm
  AG->>STK: POST /stocks/A-100/receipts (key=actionId:1)
  Note over STK: [Tx] stock_receipt INSERT<br/>on_hand += 50, version += 1<br/>outbox: StockReceived
  STK-->>AG: 201 {receiptId, snapshot}
  AG->>AG: 같은 sku의 STOCK_SHORT 주문 조회(readModel)<br/>+ 정책 검색(재처리 우선순위)
  AG->>OP: 후속 카드 [재처리 1023 · 30개, 1024 · 20개]
  OP->>AG: [예]
  loop 항목마다
    AG->>ORD: POST /orders/{id}/retry (key=actionId:n)
    Note over ORD: [Tx] FOR UPDATE<br/>STOCK_SHORT → PENDING, retry_count+1<br/>outbox: OrderRetryRequested
  end
  ORD->>K: OrderRetryRequested ×2
  K->>STK: 예약 시도 (1장과 같은 로직)
  STK->>K: StockReserved / StockReserveFailed
  K->>ORD: → CONFIRMED / STOCK_SHORT
```

## 4. 출고

```mermaid
sequenceDiagram
  autonumber
  participant AG as 에이전트
  participant ORD as 주문 서비스
  participant K as Kafka
  participant STK as 재고 서비스

  AG->>ORD: POST /orders/1023/ship (key)
  Note over ORD: [Tx] FOR UPDATE<br/>CONFIRMED → SHIPPED<br/>outbox: OrderShipped
  ORD-->>AG: 200 {status: SHIPPED}
  ORD->>K: OrderShipped
  K->>STK: OrderShipped
  Note over STK: [Tx] reservation FOR UPDATE (RESERVED 확인)<br/>UPDATE stock SET on_hand -= q, reserved -= q<br/>reservation → SHIPPED<br/>outbox: StockShipped
```

**출고는 재고 응답을 기다리지 않습니다.** CONFIRMED라는 것은 예약이 잡혀 있다는 뜻이고, `reserved <= on_hand` 제약 때문에 예약분은 반드시 실재고 안에 있습니다. 실패할 수 없는 단계라서 보상도, `SHIPPING` 같은 중간 상태도 두지 않습니다.

## 5. 취소 (보상)

```mermaid
sequenceDiagram
  autonumber
  participant AG as 에이전트
  participant ORD as 주문 서비스
  participant K as Kafka
  participant STK as 재고 서비스

  AG->>ORD: POST /orders/1023/cancel (key)
  Note over ORD: [Tx] FOR UPDATE<br/>CONFIRMED → CANCELLED<br/>outbox: OrderCancelled(previousStatus=CONFIRMED)
  ORD->>K: OrderCancelled
  K->>STK: OrderCancelled
  Note over STK: [Tx] reservation 조회<br/>RESERVED → reserved -= q, RELEASED<br/>outbox: StockReleased
```

## 6. 경계 케이스: PENDING 중 취소와 예약 결과가 엇갈림

```mermaid
sequenceDiagram
  autonumber
  participant ORD as 주문 서비스
  participant K as Kafka (order-events, 파티션 P)
  participant STK as 재고 서비스

  ORD->>K: OrderCreated(1023)
  ORD->>ORD: 운영자 취소 → CANCELLED
  ORD->>K: OrderCancelled(1023)
  Note over K: 같은 키(1023) → 같은 파티션 P<br/>Created 다음에 Cancelled 순서 보장
  K->>STK: ① OrderCreated → 예약 성공 → StockReserved 발행
  K->>STK: ② OrderCancelled → 예약 RESERVED → 해제 → StockReleased
  STK->>ORD: StockReserved (늦게 도착)
  Note over ORD: 주문은 CANCELLED → confirm()이 false<br/>무시하고 processed 기록만
```

결과적으로 **예약은 해제되고 주문은 취소된 상태로 일치**합니다. 주문 서비스가 따로 해제를 다시 요청할 필요가 없습니다.

반대로 OrderCancelled가 어떤 이유로 OrderCreated보다 먼저 처리되면(예: 운영 중 토픽 재생성), 재고 서비스는 `RELEASED`·수량 0 방어행을 만듭니다. 뒤늦게 온 OrderCreated는 이 행을 보고 예약하지 않습니다.

## 7. 타임아웃

```mermaid
sequenceDiagram
  autonumber
  participant S as 주문 서비스 스케줄러 (1분마다)
  participant ORD as 주문 서비스
  participant K as Kafka
  participant STK as 재고 서비스

  S->>ORD: PENDING 이고 pending_since < now-10분 인 주문 ID 목록
  loop 주문마다 (개별 트랜잭션)
    Note over ORD: [Tx] FOR UPDATE<br/>timeout(): PENDING이면 TIMEOUT<br/>outbox: OrderCancelled(reason=TIMEOUT)
  end
  ORD->>K: OrderCancelled
  K->>STK: 혹시 잡힌 예약이 있으면 해제
```

PENDING이 10분 넘게 남는 경우는 재고 서비스가 오래 멈춰 있을 때입니다. 재고 서비스가 복구되면 밀린 OrderCreated → OrderCancelled 순서로 처리하므로 예약이 남지 않습니다.

## 8. 장애 시나리오: 알림 서비스 중단

1. 알림 서비스 중지
2. 주문 등록 → 예약 → 확정까지 정상 진행 (알림은 Saga 참여자가 아님)
3. OrderConfirmed는 Kafka에 남아 있음 (`notification-service` 그룹 오프셋이 멈춤)
4. 알림 서비스 재시작 → 멈춘 오프셋부터 소비 → 알림 저장 → 접속 중인 화면에 SSE 전송
5. 화면이 재연결하면 `Last-Event-ID` 이후 알림을 다시 받음

## 9. 장애 시나리오: 재고 서비스 중단

1. 재고 서비스 중지 → 주문은 PENDING으로 접수됨 (화면에 "처리 중")
2. 10분 안에 복구 → 밀린 OrderCreated 처리 → 정상 확정
3. 10분 넘게 중단 → 타임아웃 → TIMEOUT, OrderCancelled 발행 → 복구 후 재고 서비스가 Created(예약) → Cancelled(해제) 순서로 처리
