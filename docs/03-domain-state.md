# 03. 도메인 상태 전이

> v0.2.0

상태 전이는 엔티티 메서드로만 일어납니다. 허용되지 않는 전이는 `InvalidStateTransitionException`을 던지고, API에서는 **409 `INVALID_ORDER_STATE`**가 됩니다.

## 1. 주문 (orders.status) — 주문 서비스만 변경

```mermaid
stateDiagram-v2
  [*] --> PENDING : 등록 API / OrderCreated
  PENDING --> CONFIRMED : StockReserved 수신 / OrderConfirmed
  PENDING --> STOCK_SHORT : StockReserveFailed 수신 / OrderStockShort
  PENDING --> CANCELLED : 취소 API / OrderCancelled
  PENDING --> TIMEOUT : 10분 경과 (스케줄러) / OrderCancelled
  STOCK_SHORT --> PENDING : 재처리 API / OrderRetryRequested
  STOCK_SHORT --> CANCELLED : 취소 API / OrderCancelled
  CONFIRMED --> SHIPPED : 출고 API / OrderShipped
  CONFIRMED --> CANCELLED : 취소 API / OrderCancelled
  SHIPPED --> [*]
  CANCELLED --> [*]
  TIMEOUT --> [*]
```

| 현재 | 계기 | 다음 | 발행 이벤트 | 비고 |
|---|---|---|---|---|
| (없음) | `POST /orders` | PENDING | OrderCreated | `pending_since = now()` |
| PENDING | StockReserved 수신 | CONFIRMED | OrderConfirmed | |
| PENDING | StockReserveFailed 수신 | STOCK_SHORT | OrderStockShort | `short_reason` 기록 |
| PENDING | `POST /orders/{id}/cancel` | CANCELLED | OrderCancelled | 예약이 늦게 잡혀도 재고 서비스가 해제 |
| PENDING | 10분 경과 | TIMEOUT | OrderCancelled (`reason=TIMEOUT`) | |
| STOCK_SHORT | `POST /orders/{id}/retry` | PENDING | OrderRetryRequested | `retry_count + 1`, `pending_since = now()` |
| STOCK_SHORT | `POST /orders/{id}/cancel` | CANCELLED | OrderCancelled | 예약 없음 → 재고 측 변화 없음 |
| CONFIRMED | `POST /orders/{id}/ship` | SHIPPED | OrderShipped | |
| CONFIRMED | `POST /orders/{id}/cancel` | CANCELLED | OrderCancelled | 재고 측 예약 해제(보상) |
| CANCELLED, TIMEOUT | StockReserved / StockReserveFailed 늦게 수신 | 변화 없음 | 없음 | 무시하고 processed 기록만 |
| CONFIRMED | StockReserved 중복 수신 | 변화 없음 | 없음 | 무시 |
| 그 외 | API 요청 | - | - | 409 `INVALID_ORDER_STATE` |

### 엔티티 코드

```java
@Entity
@Table(name = "orders")
public class Order {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long orderId;

    @Enumerated(EnumType.STRING)
    private OrderStatus status;

    private Instant pendingSince;      // 타임아웃 판단 기준
    private int retryCount;
    @Enumerated(EnumType.STRING)
    private StockShortReason shortReason;   // common/event/type enum (INSUFFICIENT / UNKNOWN_SKU)
    private Instant updatedAt;
    // ... customerId, customerName, sku, productName, quantity, channel, createdBy, createdAt

    // ── 생성: 항상 PENDING으로 시작 ──
    public static Order create(Customer customer, String sku, String productName,
                               int quantity, OrderChannel channel, Long operatorId, Instant now) {
        Order o = new Order();
        o.status = OrderStatus.PENDING;     // 등록 직후 상태
        o.pendingSince = now;               // 타임아웃 계산 시작
        // ... 필드 대입
        return o;
    }

    // ── 재고 예약 성공 → 확정 ──
    // 반환값 true = 실제로 상태가 바뀜(이벤트 발행 필요), false = 무시할 이벤트
    public boolean confirm(Instant now) {
        if (status != OrderStatus.PENDING) return false;   // 취소·타임아웃 후 늦게 온 결과는 무시
        status = OrderStatus.CONFIRMED;
        updatedAt = now;
        return true;
    }

    // ── 재고 예약 실패 → 보류 ──
    public boolean markStockShort(StockShortReason reason, Instant now) {
        if (status != OrderStatus.PENDING) return false;
        status = OrderStatus.STOCK_SHORT;
        shortReason = reason;
        updatedAt = now;
        return true;
    }

    // ── 재처리: 보류에서만 가능 (API 요청이므로 잘못된 상태면 예외) ──
    public void retry(Instant now) {
        require(OrderStatus.STOCK_SHORT, "RETRY");
        status = OrderStatus.PENDING;
        retryCount++;
        shortReason = null;
        pendingSince = now;                 // 타임아웃 계산을 새로 시작
        updatedAt = now;
    }

    // ── 출고: 확정에서만 가능 ──
    public void ship(Instant now) {
        require(OrderStatus.CONFIRMED, "SHIP");
        status = OrderStatus.SHIPPED;
        updatedAt = now;
    }

    // ── 취소: 출고 전 상태에서만 가능, 이전 상태를 돌려줌 (이벤트에 실음) ──
    public OrderStatus cancel(Instant now) {
        if (!(status == OrderStatus.PENDING || status == OrderStatus.STOCK_SHORT
              || status == OrderStatus.CONFIRMED)) {
            throw new InvalidStateTransitionException(status, "CANCEL");
        }
        OrderStatus previous = status;
        status = OrderStatus.CANCELLED;
        updatedAt = now;
        return previous;
    }

    // ── 타임아웃: 스케줄러 호출, PENDING일 때만 ──
    public boolean timeout(Instant now) {
        if (status != OrderStatus.PENDING) return false;    // 스캔과 확정 사이에 바뀌었으면 건너뜀
        status = OrderStatus.TIMEOUT;
        updatedAt = now;
        return true;
    }

    private void require(OrderStatus expected, String action) {
        if (status != expected) throw new InvalidStateTransitionException(status, action);
    }
}
```

**API로 들어온 전이는 예외, 이벤트로 들어온 전이는 false 반환**으로 구분합니다. 이벤트는 늦게 오거나 중복으로 오는 게 정상이라 예외를 던지면 재시도만 반복되기 때문입니다.

## 2. 재고 예약 (stock_reservation.status) — 재고 서비스만 변경

```mermaid
stateDiagram-v2
  [*] --> RESERVED : OrderCreated / OrderRetryRequested 수신, 가용재고 충분
  [*] --> RELEASED : 예약 없이 OrderCancelled 먼저 수신 (방어행, 수량 0)
  RESERVED --> RELEASED : OrderCancelled 수신 / StockReleased
  RESERVED --> SHIPPED : OrderShipped 수신 / StockShipped
  RELEASED --> [*]
  SHIPPED --> [*]
```

| 수신 이벤트 | 예약 행 상태 | 처리 | 발행 |
|---|---|---|---|
| OrderCreated / OrderRetryRequested | 없음 | 조건부 UPDATE로 예약 시도. 성공 시 RESERVED 행 생성 | StockReserved 또는 StockReserveFailed |
| OrderCreated / OrderRetryRequested | RESERVED | 이미 예약됨. 수량 변경 없이 결과만 다시 알림 | StockReserved (재발행) |
| OrderCreated / OrderRetryRequested | RELEASED | 이미 취소된 주문. 아무것도 하지 않음 | 없음 |
| OrderCancelled | RESERVED | reserved −수량, RELEASED | StockReleased |
| OrderCancelled | 없음 | RELEASED·수량 0 방어행 생성 | 없음 |
| OrderCancelled | RELEASED / SHIPPED | 무시 | 없음 |
| OrderShipped | RESERVED | on_hand −수량, reserved −수량, SHIPPED | StockShipped |
| OrderShipped | 그 외 | 데이터 불일치. ERROR 로그 + 처리 실패(재시도 후 로그) | 없음 |

## 3. 확인 작업 (pending_action.status) — 에이전트만 변경

```mermaid
stateDiagram-v2
  [*] --> PROPOSED : propose_* 도구 실행
  PROPOSED --> EXECUTING : 확인 API (낙관적 락으로 1회만)
  PROPOSED --> REJECTED : 거절 API
  PROPOSED --> EXPIRED : 5분 경과 (확인 시점 검사 + 정리 스케줄러)
  EXECUTING --> DONE : 선택 항목 전부 성공
  EXECUTING --> PARTIAL : 일부 성공
  EXECUTING --> FAILED : 전부 실패
  PARTIAL --> EXECUTING : 실패 항목 재시도 API
  FAILED --> EXECUTING : 실패 항목 재시도 API
  DONE --> [*]
  REJECTED --> [*]
  EXPIRED --> [*]
```

항목(pending_action_item.status): `WAITING` → `DONE` | `FAILED` | `SKIPPED`(체크 해제). 재시도 API는 `FAILED` 항목만 다시 실행합니다. 같은 멱등성 키를 쓰므로 실제로는 성공했는데 응답만 못 받은 항목도 안전합니다.

"실패"는 **서비스 API 호출이 실패**한 경우입니다(서비스 다운, 409 상태 위반 등). 재고 부족은 실패가 아닙니다. 주문은 정상 등록되고 이후 Saga 결과로 보류됩니다.
