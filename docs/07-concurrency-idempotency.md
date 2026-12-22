# 07. 동시성 제어와 멱등성

> v0.2.0 · 구현 위치: 각 서비스 `application`, 공통 부분은 `common/{idempotency,inbox,outbox}`

## 1. 한눈에 보기

| 대상 | 문제 | 기법 | 위치 |
|---|---|---|---|
| 주문 상태 전이 | 출고·취소·확정이 같은 주문에 동시에 들어옴 | **비관적 락** `SELECT ... FOR UPDATE` | 주문 서비스 |
| 재고 수량 (예약·해제·출고·입고) | 여러 주문이 같은 품목 재고를 동시에 잡음 | **조건부 원자 UPDATE** `UPDATE ... WHERE 조건 RETURNING` | 재고 서비스 |
| 예약 행 (해제·출고) | 같은 예약을 두 번 해제 | 비관적 락 + 상태 검사 | 재고 서비스 |
| 확인 작업 (pending_action) | [예] 더블클릭, 두 탭에서 동시 확인 | **낙관적 락** `@Version` | 에이전트 |
| 쓰기 API 재요청 | 타임아웃 후 재시도, 버튼 연타 | **멱등성 키** `idempotency_record` | 주문·재고·에이전트 |
| 이벤트 중복 수신 | Kafka 최소 1회 전달 | **Inbox** `processed_events` | 모든 구독자 |
| DB 저장 vs 이벤트 발행 | 하나만 성공 | **Outbox** | 주문·재고 |
| Outbox 동시 발행 | 릴레이가 같은 행을 두 번 발행 | `FOR UPDATE SKIP LOCKED` | 주문·재고 |
| 이벤트 동시 처리 | 리스너 3스레드가 이벤트를 동시에 처리 | **키 = 주문 ID, 파티션 하나는 스레드 하나만** (9장) | 모든 구독자 |
| readModel 재고 순서 | 옛 이벤트가 나중에 도착 | **버전 비교 덮어쓰기** | 프로젝터 |

## 2. 기초: 왜 락이 필요한가

재고 10개에 주문 두 건(각 8개)이 동시에 예약을 시도하는 가장 단순한 경우입니다.

```
시간  요청 A (8개)                         요청 B (8개)
 1    SELECT available → 10
 2                                         SELECT available → 10
 3    10 >= 8 이니 reserved = 0 + 8 저장
 4                                         10 >= 8 이니 reserved = 0 + 8 저장   ← A의 결과를 덮어씀
결과  reserved = 8 (실제로는 16개를 팔았음)  → 초과 판매
```

"읽고 → 판단하고 → 쓰는" 사이에 다른 요청이 끼어드는 것이 문제입니다. 해결책은 세 가지입니다.

| 기법 | 방식 | 충돌 시 | 어울리는 곳 |
|---|---|---|---|
| 비관적 락 | 읽을 때 행을 잠가 다른 요청을 **기다리게** 함 | 순서대로 처리됨 | 충돌이 잦거나, 기다렸다가 순서대로 처리하는 게 자연스러운 곳 |
| 낙관적 락 | 잠그지 않고 쓸 때 **버전이 그대로인지** 확인 | 나중 요청 실패 → 재시도 또는 오류 | 충돌이 드물고, 실패를 사용자에게 알려도 되는 곳 |
| 조건부 원자 UPDATE | 읽기·판단·쓰기를 **UPDATE 한 문장**으로 | 조건 불만족 → 0행 | 숫자 증감 + 단순 조건 |

## 3. 주문: 비관적 락

### 왜 비관적 락인가

같은 주문에 대해 운영자 API(출고·취소·재처리), 이벤트 리스너(확정·보류), 스케줄러(타임아웃)가 동시에 들어올 수 있습니다. 이 경우 실패시키고 재시도하는 것보다 **줄 세워 순서대로 처리**하고, 뒤에 온 요청이 바뀐 상태를 보고 판단하는 편이 맞습니다. 잠그는 범위도 주문 한 행이고 트랜잭션이 짧아서 대기 비용이 작습니다.

### 리포지토리

```java
public interface OrderRepository extends JpaRepository<Order, Long>, OrderLocking {

    // 타임아웃 대상 ID만 먼저 가져옴 (잠그지 않음, 처리는 한 건씩 잠가서)
    @Query("select o.orderId from Order o where o.status = 'PENDING' and o.pendingSince < :limit")
    List<Long> findTimeoutCandidates(@Param("limit") Instant limit);
}

// Spring Data 조각(fragment): 이름 규칙(Impl)으로 OrderRepository 에 붙음
class OrderLockingImpl implements OrderLocking {

    // SELECT ... FROM orders WHERE order_id = ? FOR UPDATE, 3초 넘게 못 잡으면 예외
    public Optional<Order> findByIdForUpdate(long orderId) {
        jdbc.execute("SET LOCAL lock_timeout = 3000");          // 이 트랜잭션에만
        Order order = entityManager.find(Order.class, orderId, LockModeType.PESSIMISTIC_WRITE);
        jdbc.execute("SET LOCAL lock_timeout = DEFAULT");       // 같은 트랜잭션의 다른 문장에는 한도 없음
        return Optional.ofNullable(order);
    }
}
```

> **`@QueryHints(jakarta.persistence.lock.timeout = 3000)`를 쓰지 않는 이유**: Hibernate 6.6의 PostgreSQL 방언은 0(즉시 실패)과 SKIP LOCKED만 반영하고 양수 값은 무시합니다. PostgreSQL에 `FOR UPDATE WAIT n` 문법이 없기 때문입니다. 그래서 힌트만 두면 **한도 없이 기다립니다.** `IdempotencyExecutor`와 같이 `SET LOCAL lock_timeout`으로 겁니다(07a에서 확인, `OrderRepositoryIntegrationTest`).
>
> 3초를 넘기면 PostgreSQL이 `55P03 lock_not_available`을 내고 Spring은 `PessimisticLockingFailureException`으로 바꿉니다. 트랜잭션은 이미 실패 상태라 롤백됩니다. API는 이 예외를 `OrderBusyException`으로 바꿔 **409 `ORDER_BUSY`**로 응답합니다([06](06-api-spec.md) 1.3, 12 출고·취소·재처리에서 사용). 멱등성 기록도 함께 롤백되므로 같은 키로 다시 보내면 처음부터 처리됩니다. 리스너에서 나면 공통 오류 처리기가 1초 간격 3번 다시 시도합니다(9장).

### 출고 유스케이스 (API)

```java
@Service
@RequiredArgsConstructor
public class OrderCommandService {

    private final OrderRepository orders;
    private final OutboxAppender outbox;        // common: outbox INSERT
    private final Clock clock;

    @Transactional
    public OrderResult ship(Long orderId, Long operatorId) {
        // 1) 행 잠금. 다른 트랜잭션이 이 주문을 잡고 있으면 끝날 때까지 대기
        Order order = orders.findByIdForUpdate(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));

        // 2) 잠근 뒤의 최신 상태로 판단. CONFIRMED가 아니면 예외 → 409
        order.ship(clock.instant());

        // 3) 같은 트랜잭션에서 이벤트 기록 (커밋되면 반드시 발행됨)
        outbox.append(Topics.ORDER_EVENTS, order.getOrderId().toString(),
                "OrderShipped", OrderShippedPayload.from(order), operatorId);

        return OrderResult.from(order);
        // 4) 커밋 시 잠금 해제
    }
}
```

### 확정 유스케이스 (이벤트)

```java
@Transactional
public void onStockReserved(EventEnvelope e) {
    // 1) 이미 처리한 이벤트면 종료 (6장)
    if (!inbox.tryMarkProcessed(e)) return;

    StockReservedPayload p = e.payloadAs(om, StockReservedPayload.class);

    // 2) 같은 주문의 API 요청(취소 등)과 겹치지 않게 잠금
    Order order = orders.findByIdForUpdate(p.orderId())
            .orElseThrow(() -> new IllegalStateException("주문 없음: " + p.orderId()));

    // 3) PENDING일 때만 확정. 그사이 취소됐으면 false → 이벤트 무시
    if (order.confirm(clock.instant())) {
        outbox.append(Topics.ORDER_EVENTS, p.orderId().toString(),
                "OrderConfirmed", OrderConfirmedPayload.from(order), e.operatorId());
    }
}
```

### 시나리오: 취소 API와 StockReserved가 동시에

```
T1 (취소 API)                         T2 (StockReserved 리스너)
SELECT ... FOR UPDATE  → 잠금 획득
                                      SELECT ... FOR UPDATE  → 대기
PENDING → CANCELLED, outbox
COMMIT (잠금 해제)
                                      → 잠금 획득, status = CANCELLED 를 읽음
                                      confirm() == false → 아무것도 안 함
                                      COMMIT
```

### 규칙

1. 주문 상태를 바꾸는 **모든 경로**(API, 리스너, 스케줄러)는 `findByIdForUpdate`로 시작합니다. 하나라도 일반 `findById`로 읽고 바꾸면 락이 의미 없어집니다.
2. 한 트랜잭션에서 **주문 한 건만** 잠급니다. 여러 건이면 건마다 트랜잭션을 나눕니다(타임아웃 스케줄러). 여러 행을 서로 다른 순서로 잠그면 교착 상태가 생길 수 있습니다.
3. 락을 잡은 채 외부 호출(HTTP, Kafka 직접 전송)을 하지 않습니다. 이벤트는 outbox에 기록만 합니다.
4. 잠금 대기 3초 초과 → `PessimisticLockException`/`LockTimeoutException` → API는 503 응답, 리스너는 재시도합니다.

## 4. 재고: 조건부 원자 UPDATE

### 왜 락 대신 조건부 UPDATE인가

재고는 많은 주문이 몰리는 **뜨거운 행**입니다. 판단 조건이 "가용 ≥ 요청 수량" 하나뿐이라, 읽기·판단·쓰기를 UPDATE 한 문장으로 끝낼 수 있습니다. PostgreSQL은 UPDATE 중인 행에 행 잠금을 자동으로 잡으므로 문장 단위로 원자적입니다. 따로 SELECT FOR UPDATE를 할 필요가 없고 잠금 시간도 가장 짧습니다.

### 리포지토리 (PostgreSQL `RETURNING`으로 변경 후 값을 바로 받기)

```java
public interface StockRepository extends JpaRepository<Stock, String> {

    // 예약: 가용재고가 충분할 때만 1행 갱신, 아니면 0행 (Optional.empty)
    @Query(value = """
        UPDATE stock
           SET reserved = reserved + :qty,
               version  = version + 1,            -- 이벤트 snapshot.stockVersion
               updated_at = now()
         WHERE sku = :sku
           AND on_hand - reserved >= :qty         -- 판단 조건을 WHERE에
        RETURNING on_hand AS onHand, reserved, version
        """, nativeQuery = true)
    Optional<StockNumbers> tryReserve(@Param("sku") String sku, @Param("qty") int qty);

    // 해제: 예약분 반납 (예약 행으로 수량을 확인한 뒤 호출하므로 조건 없음)
    @Query(value = """
        UPDATE stock SET reserved = reserved - :qty, version = version + 1, updated_at = now()
         WHERE sku = :sku
        RETURNING on_hand AS onHand, reserved, version
        """, nativeQuery = true)
    StockNumbers release(@Param("sku") String sku, @Param("qty") int qty);

    // 출고: 실재고와 예약을 함께 차감
    @Query(value = """
        UPDATE stock SET on_hand = on_hand - :qty, reserved = reserved - :qty,
                         version = version + 1, updated_at = now()
         WHERE sku = :sku
        RETURNING on_hand AS onHand, reserved, version
        """, nativeQuery = true)
    StockNumbers ship(@Param("sku") String sku, @Param("qty") int qty);

    // 입고
    @Query(value = """
        UPDATE stock SET on_hand = on_hand + :qty, version = version + 1, updated_at = now()
         WHERE sku = :sku
        RETURNING on_hand AS onHand, reserved, version
        """, nativeQuery = true)
    Optional<StockNumbers> receive(@Param("sku") String sku, @Param("qty") int qty);
}

// 인터페이스 프로젝션: RETURNING 컬럼 별칭과 getter 이름을 맞춤
public interface StockNumbers {
    int getOnHand();
    int getReserved();
    long getVersion();
    default int getAvailable() { return getOnHand() - getReserved(); }
}
```

> `@Modifying`과 `RETURNING`을 함께 쓰는 네이티브 쿼리는 Hibernate 버전에 따라 동작이 다를 수 있습니다. 문제가 생기면 `JdbcTemplate.queryForObject`로 같은 SQL을 실행하세요. SQL은 그대로입니다.
>
> **구현(09)**: 처음부터 JdbcTemplate로 실행합니다. `StockRepository`가 Spring Data 조각 인터페이스 `StockQuantityUpdates`(`reserveIfAvailable`·`release`·`ship`·`receive`, 모두 `Optional<StockNumbers>`)를 함께 상속하므로 호출하는 쪽은 위 예시와 같습니다. 품목이 없으면 `Optional.empty()`.

### 예약 유스케이스

```java
@Transactional
public void reserve(EventEnvelope e) {
    if (!inbox.tryMarkProcessed(e)) return;                        // 중복 이벤트
    ReserveCommand c = ReserveCommand.from(e);                      // orderId, sku, qty

    // 1) 이 주문의 예약 행 확인 (있으면 잠금)
    Optional<StockReservation> existing = reservations.findByIdForUpdate(c.orderId());
    if (existing.isPresent()) {
        StockReservation r = existing.get();
        if (r.isReserved()) {                                       // 이미 예약됨 (재전송 등)
            publishReserved(c, stocks.currentNumbers(c.sku()), e); // 결과만 다시 알림
        }
        return;                                                     // RELEASED/SHIPPED → 무시
    }

    // 2) 품목 존재 확인
    if (!products.existsById(c.sku())) {
        publishFailed(c, "UNKNOWN_SKU", null, e);
        return;
    }

    // 3) 조건부 UPDATE 한 문장으로 예약 시도
    stocks.tryReserve(c.sku(), c.qty()).ifPresentOrElse(
        numbers -> {                                                // 성공
            reservations.save(StockReservation.reserved(c.orderId(), c.sku(), c.qty()));
            publishReserved(c, numbers, e);
        },
        () -> publishFailed(c, "INSUFFICIENT",                     // 실패: 변경 없음
                stocks.currentNumbers(c.sku()).getAvailable(), e)
    );
}
```

### 해제·출고 유스케이스: 예약 행을 비관적 락으로

```java
@Transactional
public void release(EventEnvelope e) {
    if (!inbox.tryMarkProcessed(e)) return;
    OrderCancelledPayload p = e.payloadAs(om, OrderCancelledPayload.class);

    reservations.findByIdForUpdate(p.orderId()).ifPresentOrElse(
        r -> {
            if (!r.isReserved()) return;                     // 이미 해제/출고됨 → 무시
            StockNumbers n = stocks.release(r.getSku(), r.getQuantity());
            r.markReleased();                                // RESERVED → RELEASED
            outbox.append(Topics.STOCK_EVENTS, p.orderId().toString(), "StockReleased",
                    StockChangedPayload.of(r, n), e.operatorId());
        },
        // 예약보다 취소가 먼저 온 경우: 방어행을 남겨 뒤늦은 예약을 막음
        () -> reservations.save(StockReservation.releasedTombstone(p.orderId(), p.sku()))
    );
}
```

**잠금 순서는 항상 `stock_reservation` → `stock`** 입니다. 예약·해제·출고 모두 같은 순서를 지켜 교착 상태를 피합니다. (입고는 예약 행을 건드리지 않고 `stock`만 갱신합니다.)

## 5. 확인 작업: 낙관적 락

### 왜 낙관적 락인가

[예] 버튼 충돌은 드물게 일어나고(더블클릭, 탭 두 개), 충돌하면 **두 번째 요청을 실패시키는 것이 정답**입니다. 기다렸다가 두 번째도 실행하면 안 되기 때문입니다. 또 확인 처리 중에는 다른 서비스로 HTTP 호출을 하므로, 그동안 DB 행을 잠가 두는 비관적 락은 맞지 않습니다.

```java
@Entity
public class PendingAction {
    @Id private UUID actionId;
    @Version private int version;                 // UPDATE ... WHERE version = ? 자동 추가
    @Enumerated(EnumType.STRING) private ActionStatus status;
    private Instant expiresAt;
    private Long operatorId;
    // ...

    public void startExecution(Long operatorId, Instant now) {
        if (!this.operatorId.equals(operatorId)) throw new ForbiddenActionException();
        if (status != ActionStatus.PROPOSED) throw new ActionAlreadyHandledException(actionId);
        if (now.isAfter(expiresAt)) { status = ActionStatus.EXPIRED; throw new ActionExpiredException(actionId); }
        status = ActionStatus.EXECUTING;
        confirmedBy = operatorId;
        confirmedAt = now;
    }
}
```

```java
public ActionResult confirm(UUID actionId, Long operatorId, Set<Integer> selected) {
    // 1단계 (짧은 트랜잭션): PROPOSED → EXECUTING 선점
    try {
        tx.executeWithoutResult(s -> {
            PendingAction a = actions.findById(actionId).orElseThrow(...);
            a.startExecution(operatorId, clock.instant());   // 상태 검사 + 변경
            a.applySelection(selected);                       // 체크 해제 항목 SKIPPED
        });                                                   // 커밋 시 version 비교
    } catch (ObjectOptimisticLockingFailureException ex) {
        // 다른 요청이 먼저 EXECUTING으로 바꿈 → 두 번째 클릭
        throw new ActionAlreadyHandledException(actionId);    // 409
    }

    // 2단계 (트랜잭션 밖): 항목마다 서비스 API 호출 (멱등성 키 = actionId:itemNo)
    List<ItemResult> results = executor.executeItems(actionId);

    // 3단계 (짧은 트랜잭션): 항목 결과·최종 상태 저장
    return tx.execute(s -> actionResultWriter.write(actionId, results));
}
```

**DB 잠금을 잡은 채 다른 서비스를 호출하지 않는 것**이 핵심입니다. 1단계에서 상태를 `EXECUTING`으로 바꿔 선점했으므로, 2단계 동안 들어온 다른 확인 요청은 `ACTION_ALREADY_HANDLED`로 걸러집니다.

2단계 중 서버가 죽으면 작업이 `EXECUTING`에 남습니다. 정리 스케줄러(`PendingActionScheduler`, 1분 주기)가 `agent.action.stuck-after`(10분)보다 오래 `EXECUTING` 인 작업을 같은 멱등성 키로 다시 실행해서 `DONE`/`PARTIAL`/`FAILED`로 마무리합니다. 이미 성공한 항목은 서비스가 저장된 응답을 그대로 돌려줍니다. 10분은 정상 실행의 최대 시간(50항목 × (연결 2초 + 응답 5초) ≈ 6분)보다 길게 잡은 값이라, 아직 실행 중인 작업을 복구하지 않습니다.

**확인 API 의 멱등성 키와 함께 쓸 때 (22b):** 컨트롤러의 `IdempotencyExecutor` 가 바깥에 트랜잭션을 열기 때문에, 1·3단계는 `REQUIRES_NEW` 로 따로 커밋합니다. 같이 묶이면 `EXECUTING` 선점이 끝까지 커밋되지 않아 다른 요청에 보이지 않습니다. 바깥 트랜잭션이 2단계 동안 잡고 있는 것은 그 키의 `idempotency_record` 행뿐이라, 같은 키 재요청만 기다렸다가 처음 응답을 받고 작업 행은 잠그지 않습니다.

## 6. 이벤트 수신 멱등성 (Inbox)

Kafka는 "최소 1회" 전달입니다. 처리는 끝났는데 오프셋 커밋 전에 서비스가 죽으면 같은 이벤트가 다시 옵니다.

```java
// common/inbox/InboxGuard.java
@Component
@RequiredArgsConstructor
public class InboxGuard {

    private final JdbcTemplate jdbc;

    /**
     * 처음 보는 이벤트면 기록하고 true, 이미 처리했으면 false.
     * 반드시 업무 처리와 "같은 트랜잭션" 안에서 호출해야 함:
     *   - 업무 처리가 실패해 롤백되면 이 기록도 함께 롤백 → 재시도 시 다시 처리됨
     *   - 커밋되면 기록도 남음 → 재전달 시 건너뜀
     */
    @Transactional(propagation = Propagation.MANDATORY)   // 바깥 트랜잭션 없이 호출하면 예외
    public boolean tryMarkProcessed(EventEnvelope e) {
        int inserted = jdbc.update("""
            INSERT INTO processed_events (event_id, event_type) VALUES (?, ?)
            ON CONFLICT (event_id) DO NOTHING
            """, e.eventId(), e.eventType());              // 중복이면 예외 없이 0행
        return inserted == 1;
    }
}
```

`ON CONFLICT DO NOTHING`을 쓰는 이유는, PK 충돌 예외를 잡는 방식으로 처리하면 JPA 트랜잭션이 rollback-only로 표시되어 이후 작업이 꼬이기 때문입니다.

**두 겹 방어**: eventId 중복 제거만으로는 "다른 eventId인데 같은 의미"(예: 발행 측이 재시도하며 outbox 행을 두 번 만든 버그)를 막지 못합니다. 그래서 상태 검사(예약 행이 RESERVED일 때만 해제)를 함께 둡니다.

## 7. API 멱등성 키

### 7.1 규칙

| 항목 | 규칙 |
|---|---|
| 대상 | 쓰기 API 전부 ([06](06-api-spec.md)의 🔑 표시) |
| 형식 | 최대 100자 문자열. 클라이언트가 생성 |
| 생성 주체 | 에이전트 → 서비스: `{actionId}:{itemNo}` / 화면 → 에이전트 확인: `confirm:{actionId}` / 시뮬레이터: 주문마다 UUID |
| 같은 키, 같은 요청 | 처음 응답(상태 코드+본문)을 그대로 다시 반환. 업무 로직 재실행 안 함 |
| 같은 키, 다른 요청 | 422 `IDEMPOTENCY_KEY_REUSED` (메서드·경로 + 본문 SHA-256 비교. 본문은 맵 키를 정렬해 지문을 만듦) |
| 같은 키, 첫 요청 처리 중 | 두 번째 요청은 첫 요청이 끝날 때까지 DB에서 대기한 뒤 저장된 응답을 받음. 대기가 `opstalk.idempotency.lock-timeout`(기본 10초)을 넘으면 409 `IDEMPOTENCY_IN_PROGRESS` |
| 저장 대상 | 2xx 응답만. 4xx·5xx는 업무 트랜잭션과 함께 롤백되어 남지 않음 → 같은 키로 재시도하면 다시 실행 |
| 보관 | 24시간 후 스케줄러가 삭제 |

### 7.2 동작 원리: 멱등성 기록을 업무와 같은 트랜잭션에

```
요청 A (key=K)                                요청 B (key=K, 거의 동시)
BEGIN
INSERT idempotency_record(K, 자리표시) → 성공
업무 로직 (주문 FOR UPDATE, 상태 변경, outbox)
                                              BEGIN
                                              INSERT idempotency_record(K) ON CONFLICT DO NOTHING
                                              → K 행이 A의 미커밋 INSERT에 걸려 "대기"
UPDATE idempotency_record SET 응답 저장
COMMIT
                                              → 대기 풀림, 충돌이라 0행
                                              SELECT idempotency_record(K) → A의 응답
                                              COMMIT, A와 같은 응답 반환
```

A가 실패해 롤백되면 K 행도 사라지므로, B의 INSERT가 성공하고 B가 정상 실행됩니다.

### 7.3 구현

```java
// common/idempotency/IdempotencyExecutor.java
@Component
@RequiredArgsConstructor
public class IdempotencyExecutor {

    private final JdbcTemplate jdbc;
    private final ObjectMapper om;
    private final TransactionTemplate tx;            // 업무 로직과 같은 트랜잭션을 여기서 염

    public <T> ResponseEntity<T> execute(String key, HttpServletRequest req, Object body,
                                         Class<T> type, Supplier<ResponseEntity<T>> business) {
        if (key == null || key.isBlank()) throw new IdempotencyKeyRequiredException();
        String hash = sha256(om.writeValueAsString(body));                  // 요청 내용 지문

        return tx.execute(status -> {
            // 1) 자리표시 INSERT. 다른 트랜잭션이 같은 키를 쓰는 중이면 여기서 대기
            int inserted = jdbc.update("""
                INSERT INTO idempotency_record
                    (idempotency_key, request_method, request_path, request_hash, response_status)
                VALUES (?, ?, ?, ?, 0)
                ON CONFLICT (idempotency_key) DO NOTHING
                """, key, req.getMethod(), req.getRequestURI(), hash);

            // 2) 이미 처리된 키: 저장된 응답 반환 (업무 로직 실행 안 함)
            if (inserted == 0) {
                StoredResponse saved = load(key);
                if (!saved.requestHash().equals(hash)) throw new IdempotencyKeyReusedException(key); // 422
                if (saved.status() == 0) throw new IdempotencyInProgressException(key);            // 이론상만 발생
                return ResponseEntity.status(saved.status())
                        .header("Idempotent-Replayed", "true")                  // 재생된 응답 표시
                        .body(om.convertValue(saved.body(), type));
            }

            // 3) 처음 보는 키: 업무 로직 실행 (같은 트랜잭션)
            ResponseEntity<T> res = business.get();                            // 예외 시 전체 롤백

            // 4) 응답 저장
            jdbc.update("""
                UPDATE idempotency_record SET response_status = ?, response_body = ?::jsonb
                 WHERE idempotency_key = ?
                """, res.getStatusCode().value(), om.writeValueAsString(res.getBody()), key);
            return res;
        });
    }
}
```

```java
// 컨트롤러에서 사용
@PostMapping("/orders/{orderId}/ship")
public ResponseEntity<OrderResult> ship(@PathVariable Long orderId,
                                        @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                        @RequestHeader("X-Operator-Id") Long operatorId,
                                        HttpServletRequest req) {
    return idempotency.execute(key, req, Map.of("orderId", orderId), OrderResult.class,
            () -> ResponseEntity.ok(orderCommandService.ship(orderId, operatorId)));
    // orderCommandService.ship 의 @Transactional 은 바깥 트랜잭션(TransactionTemplate)에 참여
}
```

### 7.4 에이전트가 키를 만드는 법

```java
// 항목 실행: 같은 작업·같은 항목은 몇 번을 다시 실행해도 같은 키
String key = actionId + ":" + item.getItemNo();
orderClient.retry(orderId, key, operatorId, traceId);
```

이 덕분에 에이전트가 "응답을 못 받아서 실패로 표시한 항목"을 재시도해도 주문이 두 번 처리되지 않습니다. 이미 성공한 요청이면 서비스가 저장된 200 응답을 돌려줍니다.

## 8. Outbox

### 8.1 기록 (업무 트랜잭션 안)

```java
// common/outbox/OutboxAppender.java (요약. 빈 등록은 OutboxAutoConfiguration)
public class OutboxAppender {

    private final JdbcTemplate jdbc;
    private final EnvelopeReader envelopeReader;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Transactional(propagation = Propagation.MANDATORY)   // 업무 트랜잭션 없이 부르면 예외 (실수 방지)
    public void append(String topic, String key, String eventType, Object payload, Long operatorId) {
        EventEnvelope envelope = new EventEnvelope(
                UUID.randomUUID(),                          // eventId
                eventType, EventEnvelope.CURRENT_SCHEMA_VERSION, clock.instant(),
                aggregateTypeOf(topic), key,                // order-events → ORDER, stock-events → STOCK
                TraceContext.currentTraceId(),              // 요청·이벤트에서 이어받은 traceId (시스템 발생이면 null)
                operatorId,
                objectMapper.valueToTree(payload));
        jdbc.update("""
            INSERT INTO outbox (event_id, event_type, topic, message_key, payload)
            VALUES (?, ?, ?, ?, ?::jsonb)
            """, envelope.eventId(), eventType, topic, key, envelopeReader.write(envelope));
        // 커밋되면 반드시 발행 대상
    }
}
```

- **JPA 엔티티 없이 JDBC로 기록합니다.** 같은 DB 커넥션을 쓰므로 서비스의 JPA 트랜잭션에 그대로 참여합니다(업무 변경과 함께 커밋·롤백). 릴레이·Inbox도 JDBC라 방식이 같고, 서비스마다 `@EntityScan`에 common 패키지를 넣을 필요가 없습니다.
- **켜는 방법**: 이벤트를 발행하는 서비스(주문·재고)만 `application.yml`에 아래를 두고, Flyway에 outbox 테이블([ddl/common-tables.sql](ddl/common-tables.sql))을 넣습니다. 알림·프로젝터처럼 outbox 테이블이 없는 서비스에서 릴레이가 돌지 않게 하기 위해서입니다.

```yaml
opstalk:
  outbox:
    enabled: true          # Appender·릴레이·정리 스케줄러 등록 (기본 false)
    # poll-interval: 500ms # 릴레이 주기
    # batch-size: 100      # 한 번에 가져오는 미발행 행 수
    # send-timeout: 5s     # Kafka 전송 확인 대기. 넘으면 실패로 기록하고 다음 주기에 다시
    # retention: 7d        # 발행 끝난 행 보관 기간
    # max-drain: 5s       # 배치가 가득 차면 쉬지 않고 이어 보내는 시간의 상한 (한 주기)
    # cleanup-cron: "0 0 4 * * *"
```

### 8.2 발행 (릴레이)

```java
// common/outbox/OutboxRelay.java
@Component
@RequiredArgsConstructor
public class OutboxRelay {

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate tx;

    @Scheduled(fixedDelayString = "${opstalk.outbox.poll-interval:500ms}")   // 0.5초마다
    public void publishBatch() {
        tx.executeWithoutResult(s -> {
            // 1) 미발행 행을 순서대로 잠금. 다른 릴레이가 잡은 행은 건너뜀
            List<OutboxRow> rows = jdbc.query("""
                SELECT id, event_id, event_type, topic, message_key, payload::text AS payload
                  FROM outbox
                 WHERE published_at IS NULL
                 ORDER BY id
                 LIMIT 100
                 FOR UPDATE SKIP LOCKED
                """, OutboxRow.MAPPER);

            // 2) 묶음을 id 순서로 모두 보냄 (응답을 기다리지 않음)
            // 헤더에 eventType·traceId (docs/04 2장)
            List<CompletableFuture<?>> sent = new ArrayList<>();
            for (OutboxRow r : rows) {
                ProducerRecord<String, String> rec = new ProducerRecord<>(r.topic(), r.key(), r.payload());
                rec.headers().add(EventHeaders.EVENT_TYPE, r.eventType().getBytes(UTF_8));
                rec.headers().add(EventHeaders.TRACE_ID, traceIdOf(r).getBytes(UTF_8));  // 봉투에 traceId 가 있을 때만
                sent.add(kafka.send(rec));
            }

            // 3) 응답(acks=all)을 id 순서로 확인. 앞에서부터 연달아 성공한 수만 셈
            int ok = 0;
            for (int i = 0; i < sent.size(); i++) {
                try {
                    sent.get(i).get(remainingNanos(deadline), TimeUnit.NANOSECONDS);   // 묶음 전체 5초 안
                    ok++;
                } catch (Exception ex) {
                    // 4) 실패: 이 행에만 사유를 기록하고 멈춤 → 다음 주기에 이 행부터 다시 (같은 키의 순서 유지)
                    jdbc.update("UPDATE outbox SET attempt_count = attempt_count + 1, last_error = ? WHERE id = ?",
                            ex.getMessage(), rows.get(i).id());
                    break;
                }
            }

            // 5) 성공한 행을 한 번에 표시
            jdbc.update("UPDATE outbox SET published_at = now(), attempt_count = attempt_count + 1 WHERE id = ANY (?)",
                    idsOf(rows.subList(0, ok)));
        });
    }

}

// common/outbox/OutboxCleanupScheduler.java
@Scheduled(cron = "${opstalk.outbox.cleanup-cron:0 0 4 * * *}")   // 매일 04시: 발행 끝난 지 7일 지난 행 삭제 (미발행 행은 남김)
public void cleanup() {
    jdbc.update("DELETE FROM outbox WHERE published_at < ?", Timestamp.from(clock.instant().minus(retention)));
}
```

| 상황 | 결과 |
|---|---|
| 전송 성공 후 `published_at` 갱신 전에 서버 다운 | 재시작 후 같은 행을 다시 전송 → **중복 발행** → 수신 측 Inbox가 걸러냄 |
| Kafka 다운 | 전송 실패, 행이 그대로 남음 → Kafka 복구 후 순서대로 발행 |
| 실패 시 `break`하는 이유 | 앞 행을 건너뛰고 뒤 행을 발행 표시하면 같은 주문의 이벤트 순서가 뒤집힐 수 있음. 실패한 행 뒤에 이미 나간 행은 발행 표시를 하지 않아 다음 주기에 한 번 더 나가고, 수신 측 Inbox가 걸러냄 |
| 묶음으로 보내는 이유 | 행마다 응답을 기다리면 Kafka 왕복 시간만큼 줄을 서서, 주문 서비스 릴레이가 초당 약 320행에서 밀렸음. 프로듀서 하나가 id 순서로 보내고 멱등 프로듀서(`enable.idempotence`)가 파티션 안 순서를 지키므로, 스레드를 늘리지 않고 묶음으로 보냄 ([performance.md](performance.md) 6.3) |
| 밀려 있음 (가져온 행이 `batch-size` 만큼 참) | 0.5초 쉬지 않고 바로 다음 배치를 보냄 (`drain()`). 덜 찬 배치가 나오거나 `max-drain`(5초)이 지나면 멈춤. 스케줄러 스레드 1개를 주문 타임아웃 검사 등과 나눠 쓰므로 상한을 둠 ([performance.md](performance.md) 5장) |

## 9. Kafka 설정 (common/kafka)

아래 기본값은 `common`의 `KafkaDefaultsEnvironmentPostProcessor`가 **모든 서비스에 가장 낮은 우선순위로** 넣습니다. 서비스 `application.yml`에는 `bootstrap-servers`와 `consumer.group-id`만 두고, 바꿔야 할 때만 같은 키를 적습니다(서비스 값이 이김). 직렬화는 Spring Boot 기본값(String)을 씁니다.

| 키 | 기본값 |
|---|---|
| `spring.kafka.producer.acks` | `all` |
| `spring.kafka.producer.properties.enable.idempotence` | `true` |
| `spring.kafka.consumer.enable-auto-commit` | `false` |
| `spring.kafka.consumer.auto-offset-reset` | `earliest` |
| `spring.kafka.listener.ack-mode` | `record` |
| `spring.kafka.listener.concurrency` | `3` (토픽 파티션 수) |

참고용 전체 모양:

```yaml
spring:
  kafka:
    bootstrap-servers: ${KAFKA_BOOTSTRAP:localhost:9092}
    producer:
      acks: all                        # 브로커 기록 확인 후 성공
      properties:
        enable.idempotence: true       # 프로듀서 재시도 시 브로커 측 중복 방지
        max.in.flight.requests.per.connection: 5
      key-serializer: org.apache.kafka.common.serialization.StringSerializer
      value-serializer: org.apache.kafka.common.serialization.StringSerializer
    consumer:
      enable-auto-commit: false        # 처리 끝난 뒤에만 커밋
      auto-offset-reset: earliest      # 새 그룹은 처음부터 (readModel 재구축에 필요)
      key-deserializer: org.apache.kafka.common.serialization.StringDeserializer
      value-deserializer: org.apache.kafka.common.serialization.StringDeserializer
    listener:
      ack-mode: record                 # 레코드 하나 처리 성공 시 커밋
      concurrency: 3                   # 리스너 스레드 = 파티션 수
```

**리스너 동시성과 순서.** 서비스마다 리스너 스레드 3개가 파티션을 하나씩 맡습니다. 한 파티션은 한 스레드만 읽고, 모든 이벤트의 키가 주문 ID라 같은 주문의 이벤트는 같은 파티션에 들어갑니다. 그래서 **같은 주문은 순서대로, 다른 주문만 동시에** 처리됩니다. 다른 주문이 같은 품목 재고를 동시에 잡는 것은 재고의 조건부 원자 UPDATE(4장)가 막고, readModel 재고 현황은 버전 비교 덮어쓰기가 막습니다. 같은 품목 주문 사이의 예약 순서(선착순)는 보장하지 않습니다 ([performance.md](performance.md) 6.6). 파티션이 3개라 스레드를 3보다 늘려도 남는 스레드는 놉니다.

```java
// common/kafka/CommonKafkaAutoConfiguration.java — Spring Boot 가 모든 @KafkaListener 컨테이너에 연결
@Bean
@ConditionalOnMissingBean(CommonErrorHandler.class)   // 서비스가 직접 만들면 그것을 씀
public DefaultErrorHandler kafkaErrorHandler() {
    // 1초 간격 3회 재시도 후 로그만 남기고 다음 레코드로 (DLQ는 확장 범위). 로그에는 헤더의 traceId
    DefaultErrorHandler h = new DefaultErrorHandler(
            (record, ex) -> log.error("이벤트 처리 최종 실패 topic={} partition={} offset={} key={} value={}",
                    record.topic(), record.partition(), record.offset(), record.key(), record.value(), ex),
            new FixedBackOff(1000L, 3L));
    h.addNotRetryableExceptions(EventFormatException.class, JsonProcessingException.class);  // 파싱 불가는 재시도 무의미
    return h;
}
```

## 10. 트랜잭션 기본값

| 항목 | 값 |
|---|---|
| 격리 수준 | READ COMMITTED (PostgreSQL 기본) |
| 잠금 대기 | 3초. `SET LOCAL lock_timeout` 으로 겁니다 (JPA 힌트는 PostgreSQL 에서 무시됨, 3장). 주문: `OrderLockingImpl`, 재고 Saga: `LockTimeouts.limit(SAGA)` |
| 트랜잭션 안에서 금지 | 외부 HTTP 호출, Kafka 직접 전송, LLM 호출 |
| 리스너 트랜잭션 | application 서비스 메서드의 `@Transactional`. Kafka 트랜잭션은 쓰지 않음 (Outbox로 대체) |

## 11. PR 체크리스트

- [ ] 상태를 바꾸는 코드가 `findByIdForUpdate`(주문) 또는 조건부 UPDATE(재고)를 쓰는가
- [ ] 쓰기 API가 `IdempotencyExecutor`를 거치는가
- [ ] 이벤트 리스너가 `InboxGuard.tryMarkProcessed`로 시작하는가
- [ ] 이벤트 발행이 `OutboxAppender`를 통해 업무와 같은 트랜잭션에서 일어나는가
- [ ] 트랜잭션 안에서 외부 호출을 하지 않는가
- [ ] 늦게·중복으로 온 이벤트에서 예외 대신 무시(false 반환)하는가
- [ ] 동시성 테스트(13장)를 추가했는가
