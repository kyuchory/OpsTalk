# 09. readModel

> v0.2.0 · 모듈: `readmodel-projector` · 스키마: `readmodel`

## 1. 한 줄 정의

주문·재고 이벤트를 받아 **조회하기 좋은 모양으로 미리 합쳐 둔 사본**입니다. 에이전트의 목록·집계 조회와 현황 화면이 이 사본을 읽습니다. (CQRS의 Query 쪽)

## 2. 왜 필요한가

"A-100 때문에 보류된 주문, 지금 가용재고로 풀 수 있어?"에 답하려면 주문(order_svc)과 재고(stock_svc)를 JOIN해야 합니다. 하지만 두 테이블은 다른 스키마에 있고, 에이전트 계정에는 둘 다 권한이 없습니다(일부러 막음). readModel은 두 데이터를 이벤트로 받아 **한 스키마에** 모아 두므로 SQL JOIN 한 번으로 답할 수 있습니다. 조회가 아무리 많아도 원본 서비스에는 부하가 가지 않습니다.

## 3. 이벤트 → 테이블 반영 규칙

| 이벤트 | 테이블 | 반영 |
|---|---|---|
| OrderCreated | order_status | INSERT (PENDING). 이미 있으면 무시 |
| OrderCreated | stock_snapshot | `product_name`이 비어 있으면 채움 (행이 없으면 만들지 않음) |
| OrderConfirmed | order_status | status = CONFIRMED |
| OrderStockShort | order_status | status = STOCK_SHORT, short_reason |
| OrderRetryRequested | order_status | status = PENDING, short_reason = NULL |
| OrderShipped | order_status | status = SHIPPED |
| OrderCancelled | order_status | status = CANCELLED 또는 TIMEOUT(reason=TIMEOUT) |
| StockReserved / Released / Shipped / Received | stock_snapshot | snapshot으로 UPSERT. **`stock_version`이 더 클 때만** |
| StockReceived | stock_snapshot | + product_name 채움 |

- 주문 이벤트는 같은 주문끼리 순서가 보장되므로(키=orderId) 받은 순서대로 덮어씁니다.
- 재고 이벤트는 같은 품목이라도 키가 다를 수 있어 순서가 뒤바뀔 수 있으므로 버전으로 비교합니다.
- 재고는 "+50" 같은 **변화량을 더하지 않고 최종 수치를 덮어씁니다.** 중복·순서 문제에 강합니다.

## 4. 프로젝터 코드

```java
@Component
@RequiredArgsConstructor
public class OrderProjection {

    private final JdbcTemplate jdbc;
    private final InboxGuard inbox;        // readmodel.processed_events
    private final ObjectMapper om;

    @Transactional
    public void apply(EventEnvelope e) {
        if (!inbox.tryMarkProcessed(e)) return;                      // 중복 이벤트

        JsonNode p = e.payload();
        long orderId = p.get("orderId").asLong();
        Timestamp at = Timestamp.from(e.occurredAt());

        switch (e.eventType()) {
            case "OrderCreated" -> jdbc.update("""
                INSERT INTO order_status (order_id, customer_id, customer_name, customer_grade,
                                          sku, product_name, quantity, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?)
                ON CONFLICT (order_id) DO NOTHING
                """, orderId, p.get("customerId").asLong(), p.get("customerName").asText(),
                     p.get("customerGrade").asText(), p.get("sku").asText(),
                     p.get("productName").asText(), p.get("quantity").asInt(), at, at);
            case "OrderConfirmed"      -> setStatus(orderId, "CONFIRMED", null, at);
            case "OrderStockShort"     -> setStatus(orderId, "STOCK_SHORT", p.get("reason").asText(), at);
            case "OrderRetryRequested" -> setStatus(orderId, "PENDING", null, at);
            case "OrderShipped"        -> setStatus(orderId, "SHIPPED", null, at);
            case "OrderCancelled"      -> setStatus(orderId,
                    "TIMEOUT".equals(p.path("reason").asText()) ? "TIMEOUT" : "CANCELLED", null, at);
            default -> { }
        }
    }

    private void setStatus(long orderId, String status, String reason, Timestamp at) {
        jdbc.update("UPDATE order_status SET status = ?, short_reason = ?, updated_at = ? WHERE order_id = ?",
                status, reason, at, orderId);
    }
}
```

```java
@Component
@RequiredArgsConstructor
public class StockProjection {

    private final JdbcTemplate jdbc;
    private final InboxGuard inbox;

    @Transactional
    public void apply(EventEnvelope e) {
        if (!inbox.tryMarkProcessed(e)) return;
        JsonNode s = e.payload().get("snapshot");
        if (s == null) return;                                       // StockReserveFailed 등 수치 변화 없음

        jdbc.update("""
            INSERT INTO stock_snapshot (sku, product_name, on_hand, reserved, available, stock_version, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (sku) DO UPDATE SET
                product_name  = COALESCE(EXCLUDED.product_name, stock_snapshot.product_name),
                on_hand       = EXCLUDED.on_hand,
                reserved      = EXCLUDED.reserved,
                available     = EXCLUDED.available,
                stock_version = EXCLUDED.stock_version,
                updated_at    = EXCLUDED.updated_at
            WHERE stock_snapshot.stock_version < EXCLUDED.stock_version   -- 옛 이벤트는 무시
            """,
            e.payload().get("sku").asText(), e.payload().path("productName").asText(null),
            s.get("onHand").asInt(), s.get("reserved").asInt(), s.get("available").asInt(),
            s.get("stockVersion").asLong(), Timestamp.from(e.occurredAt()));
    }
}
```

> **구현(10)**: 위 코드와 규칙은 같고 구조만 나눴습니다. SQL은 `infra/OrderStatusRepository`·`StockSnapshotRepository`, Inbox·분기는 `application/OrderProjection`·`StockProjection`, 구독은 `ReadModelEventListener`(두 토픽 한 리스너, 토픽으로 분기). 주문 페이로드는 `JsonNode` 대신 계약 record(`OrderCreatedPayload` 등)로 읽습니다.

## 5. 조회 쿼리 (에이전트 `ReadModelQueries`)

```sql
-- find_stock_short_orders: 보류 주문 + 가용재고 + 거래처 등급 (재처리 판단용)
SELECT o.order_id, o.customer_name, o.customer_grade, o.sku, o.product_name,
       o.quantity, o.created_at, s.available
  FROM readmodel.order_status o
  LEFT JOIN readmodel.stock_snapshot s ON s.sku = o.sku
 WHERE o.status = 'STOCK_SHORT'
   AND (:sku IS NULL OR o.sku = :sku)
 ORDER BY (o.customer_grade = 'PRIORITY') DESC, o.created_at, o.order_id   -- 정책 3항 순서
 LIMIT 50;                                                        -- LLM 에 보내는 양 제한

-- summarize_stock_short: 품목별 보류 건수·수량 vs 가용
SELECT o.sku, MAX(o.product_name) AS product_name,
       COUNT(*) AS short_orders, SUM(o.quantity) AS short_qty,
       MAX(s.available) AS available
  FROM readmodel.order_status o
  LEFT JOIN readmodel.stock_snapshot s ON s.sku = o.sku
 WHERE o.status = 'STOCK_SHORT'
 GROUP BY o.sku
 ORDER BY short_qty DESC, o.sku;

-- list_stock
SELECT sku, product_name, on_hand, reserved, available, updated_at
  FROM readmodel.stock_snapshot
 WHERE (:availableBelow IS NULL OR available < :availableBelow)
 ORDER BY available, sku;
```

## 6. 초기 상태와 재구축

- **초기 재고**: SQL 시드로 수량을 바로 넣으면 이벤트가 없어서 readModel에 재고가 생기지 않습니다. 그래서 Flyway 시드는 `stock.on_hand = 0`으로만 만들고, 초기 수량은 **시드 러너(`StockSeedRunner`, `stock.seed.enabled` 기본 켜짐·테스트에서 끔)가 재고 서비스 입고 로직으로** 넣습니다. 입고 로직이 StockReceived를 발행하므로 readModel도 함께 채워집니다. 시드 러너는 `stock_receipt`가 비어 있을 때만 실행합니다.
- **재구축 절차** (조회 테이블 구조를 바꿨을 때)
  1. 프로젝터 중지
  2. `TRUNCATE order_status, stock_snapshot, processed_events;`
  3. 컨슈머 그룹 오프셋 초기화: `kafka-consumer-groups.sh --group readmodel-projector --reset-offsets --to-earliest --all-topics --execute`
  4. 프로젝터 시작 → 처음부터 다시 쌓음
  - 토픽 보관 기간(7일) 안의 이벤트만 다시 읽을 수 있습니다. 시연 환경은 충분합니다.

## 7. 지연과 정확성

| 성질 | 내용 | 왜 괜찮은가 |
|---|---|---|
| 지연 | 원본 변경 후 0.5~2초 (outbox 주기 + 소비) | AI는 readModel로 **제안**만 함. 제안 시 원본 재조회, 실행 시 서비스가 재검사 |
| 원본 부하 없음 | 조회가 몰려도 주문·재고 DB는 영향 없음 | CQRS의 목적 |
| 언제든 재구축 | 이벤트로 만든 사본 | 조회 요구가 바뀌면 테이블을 바꾸고 재구축 |
