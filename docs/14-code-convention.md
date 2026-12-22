# 14. 코드 컨벤션

> v0.4.0 · 적용: 모든 모듈, 프론트엔드

두 사람이 쓴 코드가 한 사람이 쓴 것처럼 보이게 하는 것이 목표입니다.
**포맷은 도구가 강제하고, 이 문서는 도구가 못 잡는 규칙**(구조, 이름, 계층 책임)을 정합니다.
여기 없는 것은 기존 문서의 예시 코드([07](07-concurrency-idempotency.md), [08](08-agent-ai.md))를 따릅니다. 그래도 애매하면 PR에서 정하고 이 문서에 추가합니다.

## 0. 자동 검사

| 대상 | 도구 | 고치기 | 검사 |
|---|---|---|---|
| Java | Spotless + google-java-format (AOSP: 들여쓰기 4칸) | `./gradlew spotlessApply` | `./gradlew build` 에 포함 (`spotlessCheck`) |
| 프론트 | Prettier + ESLint (Vue·TypeScript 권장 규칙) | `npm run format` / `npm run lint:fix` | `npm run lint`, `npm run format:check` |
| 공통 | `.editorconfig` (UTF-8, LF, 마지막 줄바꿈) | IDE가 자동 적용 | - |

- **포맷이 틀리면 빌드가 실패합니다.** 커밋 전에 `./gradlew spotlessApply`를 실행하는 습관을 들입니다.
- IntelliJ: `google-java-format` 플러그인 설치 → Settings → google-java-format → Enable, 스타일 **AOSP**. 그러면 IDE 저장 결과와 Spotless 결과가 같습니다.
- 포맷만 바꾸는 변경은 기능 PR에 섞지 않습니다.

---

## 1. 패키지 구조

### 1.1 서비스: 계층별 ([01](01-architecture.md) 4장)

서비스 하나가 이미 도메인 하나이므로, 서비스 안에서는 **계층별**로 나눕니다.

```
com.opstalk.order
├── api/          # Controller, Request/Response DTO
├── application/  # 유스케이스 서비스(@Transactional), 이벤트 리스너
├── domain/       # 엔티티, enum, 도메인 예외, 상태 전이 메서드
├── infra/        # Repository, 외부 API 클라이언트, 스케줄러
└── config/       # @Configuration, @ConfigurationProperties
```

**의존 방향** (위에서 아래로만 참조):

```
api ──► application ──► domain
             │             ▲
             └──► infra ───┘
```

| 규칙 | 이유 |
|---|---|
| `domain`은 다른 계층을 모릅니다. Spring Web·Kafka 타입을 쓰지 않습니다 (JPA 애너테이션만 허용) | 상태 전이 규칙을 단위 테스트로 바로 검증 |
| `api`는 `domain`의 엔티티를 응답으로 내보내지 않습니다. 항상 Response DTO로 바꿉니다 | 엔티티 변경이 API 계약을 깨지 않게 |
| `api`·리스너·스케줄러는 `application` 서비스만 호출합니다. Repository를 직접 부르지 않습니다 | 트랜잭션 경계를 한 곳에 |
| **다른 서비스 모듈의 클래스를 import하지 않습니다.** 공유가 필요하면 `common`으로 올립니다 (계약 PR) | 서비스 경계 유지 |

한 계층의 파일이 많아지면 하위 패키지로 나눕니다. (예: `api/order/`, `api/customer/`)

### 1.2 기능별로 나누는 모듈

| 모듈 | 구조 | 문서 |
|---|---|---|
| `common` | `event/`, `outbox/`, `inbox/`, `idempotency/`, `web/`, `kafka/` | [01](01-architecture.md) 4장 |
| `agent-service` | `api/`, `chat/`, `tools/`, `action/`, `client/`, `readmodel/`, `rag/` | [08](08-agent-ai.md) 2장 (두 사람이 패키지 단위로 나눠 맡음) |

이 모듈에서도 1.1의 의존 규칙(트랜잭션 위치, 엔티티 비노출)은 그대로 지킵니다.

---

## 2. 이름

### 2.1 클래스

| 종류 | 패턴 | 예 | 위치 |
|---|---|---|---|
| 컨트롤러 | `{대상}Controller` | `OrderController`, `CustomerController` | api |
| 요청·응답 DTO | `{동작}{대상}Request` / `{대상}Response` | `CreateOrderRequest`, `OrderResponse`, `OrderSummaryResponse` | api |
| 쓰기 유스케이스 | `{대상}CommandService` | `OrderCommandService` | application |
| 조회 유스케이스 | `{대상}QueryService` | `OrderQueryService` | application |
| 특정 흐름 전담 | `{흐름}Service` | `ReservationService`, `ProposalService` | application |
| 유스케이스 반환값 | `{대상}Result` | `OrderResult` | application |
| 이벤트 리스너 | `{토픽 주인}EventListener` | `StockEventListener` (주문 서비스가 stock-events 구독) | application |
| 엔티티 | 단수 명사 | `Order`, `Stock`, `StockReservation` | domain |
| 상태 enum | `{대상}Status` | `OrderStatus`, `ActionStatus` | domain. 단 **이벤트·API 계약에 나오는 enum은 `common/event/type`** (`OrderStatus`, `CustomerGrade` 등)에 있는 것을 그대로 씀 |
| 도메인 예외 | `{상황}Exception` | `OrderNotFoundException`, `InvalidStateTransitionException` | domain |
| 리포지토리 | `{엔티티}Repository` | `OrderRepository` | infra |
| 외부 서비스 클라이언트 | `{서비스}Client` | `OrderClient`, `StockClient` | infra (에이전트는 client) |
| 스케줄러 | `{작업}Scheduler` | `OrderTimeoutScheduler`, `OutboxCleanupScheduler` | infra |
| 설정 값 | `{영역}Properties` (record) | `OrderProperties` | config |
| 이벤트 페이로드 | `{이벤트명}Payload` (record) | `OrderCreatedPayload` | common/event |

### 2.2 메서드·변수

| 대상 | 규칙 | 예 |
|---|---|---|
| 조회 (없으면 예외) | `get{대상}` | `getOrder(id)` |
| 조회 (없을 수 있음) | `find{대상}` → `Optional` | `findByIdForUpdate(id)` |
| 목록 | `search{대상}s`, `list{대상}s` | `searchOrders(cond)` |
| 상태 전이 | 업무 동사 | `order.confirm()`, `order.ship()`, `order.cancel()` |
| 이벤트 처리 | `on{이벤트명}` | `onStockReserved(envelope)` |
| boolean | `is`/`has`/`can` | `isCancellable()`, `hasReservation()` |
| 정적 생성 | `create`, `of`, `from` | `Order.create(...)`, `OrderResponse.from(order)` |
| Repository 필드 | 복수형 | `private final OrderRepository orders;` |
| 상수 | `UPPER_SNAKE_CASE` | `MAX_RETRY_COUNT` |
| 약어 | 한 단어처럼 | `SkuCode`, `OrderId` (`SKUCode`, `orderID` 아님) |

- `null` 반환 금지. 없을 수 있으면 `Optional`, 목록은 빈 리스트를 반환합니다.
- 축약하지 않습니다. `qty` 대신 `quantity`, `ord` 대신 `order`. (반복문 인덱스 `i` 등은 예외)

### 2.3 서비스 밖으로 나가는 이름

| 대상 | 규칙 | 예 |
|---|---|---|
| REST 경로 | 복수 명사, kebab-case, 동작은 하위 경로 | `/orders/{orderId}/cancel`, `/stocks/{sku}/receipts` |
| JSON 필드 | camelCase | `customerName`, `pendingSince` |
| 쿼리 파라미터 | camelCase | `?customerId=1&status=STOCK_SHORT` |
| enum 값 | `UPPER_SNAKE_CASE` (JSON에도 그대로) | `STOCK_SHORT`, `PRIORITY` |
| Kafka 토픽 | `{주인}-events` | `order-events`, `stock-events` |
| 이벤트 타입 | 과거형 PascalCase | `OrderCreated`, `StockReserveFailed` |
| 에러 코드 | `UPPER_SNAKE_CASE`, [06](06-api-spec.md) 1.3 표에 있는 것만 | `INVALID_ORDER_STATE` |
| 테이블·컬럼 | snake_case, 단수 (`orders`만 예약어라 복수) | `stock_reservation`, `created_at` |
| 설정 키 | kebab-case | `order.pending-timeout` |

---

## 3. 계층별 작성 규칙

### 3.1 컨트롤러 (api)

```java
@RestController
@RequestMapping("/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderCommandService orderCommandService;
    private final OrderQueryService orderQueryService;

    @PostMapping
    public ResponseEntity<OrderResponse> create(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
        OrderResult result = orderCommandService.create(request.toCommand(), OperatorContext.current());
        return ResponseEntity.accepted().body(OrderResponse.from(result));
    }

    @GetMapping("/{orderId}")
    public OrderResponse get(@PathVariable Long orderId) {
        return OrderResponse.from(orderQueryService.getOrder(orderId));
    }
}
```

- 컨트롤러는 **변환과 위임만** 합니다. `if`로 업무 판단을 하지 않습니다.
- 입력 검증은 Bean Validation(`@Valid`, `@NotNull`, `@Positive`)으로 합니다. 실패하면 공통 핸들러가 `VALIDATION_FAILED`로 응답합니다.
- `try-catch`를 두지 않습니다. 예외는 `GlobalExceptionHandler`가 처리합니다.
- 응답 코드: 조회 200, 비동기 처리 시작(Saga) 202, 동기 생성 201, 본문 없는 성공 204.
- 쓰기 API는 `IdempotencyExecutor`를 거칩니다. ([07](07-concurrency-idempotency.md) 7장)

### 3.2 유스케이스 서비스 (application)

- `@Transactional`은 **이 계층의 public 메서드에만** 붙입니다. 조회 서비스는 클래스에 `@Transactional(readOnly = true)`.
- 트랜잭션 안에서 다른 서비스 HTTP 호출·LLM 호출을 하지 않습니다. ([07](07-concurrency-idempotency.md) 11장)
- 현재 시각은 `Instant.now()` 대신 **주입받은 `Clock`**으로 구합니다. 테스트에서 시간을 고정하기 위해서입니다.
- 이벤트 발행은 `OutboxAppender.append(...)`로만 합니다. `KafkaTemplate`을 직접 쓰지 않습니다.

### 3.3 이벤트 리스너 (application)

```java
@Component
@RequiredArgsConstructor
public class StockEventListener {

    private final OrderSagaService orderSagaService;
    private final EnvelopeReader envelopeReader;

    @KafkaListener(topics = Topics.STOCK_EVENTS, groupId = "order-service")
    public void listen(ConsumerRecord<String, String> record) {
        EventEnvelope envelope = envelopeReader.read(record);
        switch (envelope.eventType()) {
            case EventTypes.STOCK_RESERVED -> orderSagaService.onStockReserved(envelope);
            case EventTypes.STOCK_RESERVE_FAILED -> orderSagaService.onStockReserveFailed(envelope);
            default -> { } // 관심 없는 이벤트는 무시
        }
    }
}
```

- 리스너는 **봉투를 풀고 분기만** 합니다. 처리는 `on{이벤트명}` 서비스 메서드가 합니다.
- 서비스 메서드는 `InboxGuard.tryMarkProcessed(envelope)`로 시작합니다.
- 늦게·중복으로 온 이벤트는 예외가 아니라 **무시하고 정상 종료**합니다. 예외를 던지면 재시도 3회 후 로그로 빠집니다.

### 3.4 엔티티 (domain)

```java
@Entity
@Table(name = "orders")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long orderId;

    @Enumerated(EnumType.STRING)
    private OrderStatus status;

    private Instant pendingSince;
    // ...

    public static Order create(Customer customer, String sku, String productName, int quantity,
                               OrderChannel channel, Long createdBy, Instant now) {
        Order order = new Order();
        order.status = OrderStatus.PENDING;
        order.pendingSince = now;
        // ...
        return order;
    }

    /** 운영자 요청: 허용되지 않으면 예외 → 409 */
    public void ship(Instant now) {
        if (status != OrderStatus.CONFIRMED) {
            throw new InvalidStateTransitionException(orderId, status, OrderAction.SHIP);
        }
        status = OrderStatus.SHIPPED;
    }

    /** 이벤트 결과: 지금 상태에서 의미 없으면 false (이벤트 무시) */
    public boolean confirm(Instant now) {
        if (status != OrderStatus.PENDING) {
            return false;
        }
        status = OrderStatus.CONFIRMED;
        return true;
    }
}
```

| 규칙 | 내용 |
|---|---|
| Lombok | `@Getter`, `@NoArgsConstructor(access = PROTECTED)`만. **`@Setter`, `@Data`, `@AllArgsConstructor`, `@Builder` 금지** |
| 생성 | 정적 팩토리 `create(...)`. 생성 시점 규칙(초기 상태)을 여기서 강제 |
| 변경 | 업무 동사 메서드로만. 상태 전이 규칙은 [03](03-domain-state.md) 표와 1:1 |
| 운영자 요청 vs 이벤트 | 운영자 요청 전이는 위반 시 **예외**, 이벤트에 의한 전이는 **boolean 반환** (위 예시) |
| enum 컬럼 | `@Enumerated(EnumType.STRING)` (ORDINAL 금지) |
| 시간 | `Instant` (DB는 `TIMESTAMPTZ`, UTC). `LocalDateTime` 쓰지 않음 |
| ID | `Long` (sku처럼 업무 키가 ID인 경우 `String`) |
| 연관관계 | **다른 애그리거트는 ID로만 참조**합니다. 양방향 매핑을 만들지 않습니다. 같은 애그리거트 안(예: `PendingAction` ↔ `PendingActionItem`)만 `@OneToMany` 허용, `fetch = LAZY` |
| 낙관적 락 | 필요한 엔티티에만 `@Version` ([07](07-concurrency-idempotency.md) 5장) |
| equals/hashCode | 재정의하지 않습니다 (필요하면 ID 기준으로만) |

### 3.5 리포지토리 (infra)

- Spring Data JPA 인터페이스를 기본으로 씁니다. 메서드 이름 쿼리가 길어지면(조건 3개 이상) `@Query`로 바꿉니다.
- 동시성이 걸린 쿼리는 이름에 드러냅니다: `findByIdForUpdate`(비관적 락), `reserveIfAvailable`(조건부 UPDATE).
- 네이티브 SQL은 PostgreSQL 전용 기능(`RETURNING`, `ON CONFLICT`, `SKIP LOCKED`)이 필요할 때만 씁니다.

### 3.6 DTO

```java
public record CreateOrderRequest(
        @NotNull Long customerId,
        @NotBlank String sku,
        @Positive int quantity) {

    public CreateOrderCommand toCommand() {
        return new CreateOrderCommand(customerId, sku, quantity);
    }
}

public record OrderResponse(Long orderId, String customerName, String sku, int quantity,
                            OrderStatus status, Instant createdAt) {

    public static OrderResponse from(OrderResult r) {
        return new OrderResponse(r.orderId(), r.customerName(), r.sku(), r.quantity(),
                r.status(), r.createdAt());
    }
}
```

- 요청·응답·이벤트 페이로드·설정 값은 **모두 `record`**. record에는 Lombok을 붙이지 않습니다.
- 변환 메서드는 **받는 쪽**에 둡니다: `OrderResponse.from(result)`, `request.toCommand()`.
- 목록 응답은 [06](06-api-spec.md) 1.4 형태(`content`, `page`, `size`, `totalElements`)를 공통 record로 만들어 씁니다.

---

## 4. 예외와 에러

```java
// common/web
public abstract class BusinessException extends RuntimeException {
    private final ErrorCode errorCode;           // HTTP 상태와 code 를 함께 가짐
    private final Map<String, Object> details;   // 응답의 details
}

// order-service/domain
public class OrderNotFoundException extends BusinessException {
    public OrderNotFoundException(Long orderId) {
        super(ErrorCode.ORDER_NOT_FOUND, "주문 %d을(를) 찾을 수 없습니다.".formatted(orderId),
              Map.of("orderId", orderId));
    }
}
```

- 업무 예외는 **`BusinessException`을 상속**하고, `ErrorCode`는 [06](06-api-spec.md) 1.3 표에 있는 것만 씁니다. 새 코드가 필요하면 06 문서부터 고칩니다.
- 메시지는 **운영자가 읽는 한국어 문장**입니다. 에이전트가 그대로 보여 줄 수 있게 씁니다.
- `catch (Exception e)`는 경계(스케줄러 루프, Outbox 릴레이, 에이전트 실행기의 항목 단위)에서만 씁니다. 잡으면 반드시 로그를 남깁니다.
- 예외를 잡아서 삼키지 않습니다. 의도적으로 무시할 때는 주석으로 이유를 적습니다.
- 체크 예외를 만들지 않습니다.
- `NOT_FOUND`·`METHOD_NOT_ALLOWED`는 없는 경로·메서드용으로 공통 핸들러만 씁니다. 업무 대상이 없을 때는 `ORDER_NOT_FOUND`처럼 대상별 코드를 씁니다.
- 운영자 ID는 `OperatorContext.current()`(없으면 `null`, 시뮬레이터 같은 시스템 호출)로 꺼냅니다. 운영자가 꼭 있어야 하는 작업은 `OperatorContext.require()`(없으면 401)를 씁니다.
- 쓰기 API는 `IdempotencyExecutor.execute(key, request, 요청내용, 응답타입, () -> 업무)`로 감쌉니다. 키 헤더는 `required = false`로 받습니다(없을 때 400 `IDEMPOTENCY_KEY_REQUIRED`를 실행기가 냄). 서비스 `application.yml`에 `opstalk.idempotency.enabled: true`가 있어야 빈이 생깁니다.
- Kafka 리스너·스케줄러처럼 HTTP 요청이 아닌 곳에서는 `try (var ignored = TraceContext.open(traceId)) { ... }`로 traceId를 엽니다. 이벤트를 만들 때는 `TraceContext.currentTraceId()`로 꺼냅니다.

---

## 5. 로깅

```java
@Slf4j
// ...
log.info("주문 출고 orderId={} operatorId={}", orderId, operatorId);
log.warn("재고 예약 실패 orderId={} sku={} reason={}", p.orderId(), p.sku(), p.reason());
log.error("Outbox 발행 실패 outboxId={}", id, e);   // 예외는 마지막 인자로
```

| 레벨 | 언제 |
|---|---|
| `ERROR` | 사람이 확인해야 함 (재시도 소진, 데이터 불일치) |
| `WARN` | 예상한 실패 (재고 부족, 중복 이벤트 무시, 외부 호출 재시도) |
| `INFO` | 상태 변경 1건당 1줄 (생성, 전이, 발행) |
| `DEBUG` | 개발 중 확인용. 커밋 전 정리 |

- 문자열 더하기 대신 `{}` 자리표시자, 값은 `key=value` 형태로 남깁니다. (traceId는 로그 패턴이 자동으로 붙임)
- **API 키, JWT, 비밀번호, LLM 프롬프트 전문은 로그에 남기지 않습니다.**
- `System.out.println`, `e.printStackTrace()` 금지.

---

## 6. 설정

- 직접 만든 설정은 `@ConfigurationProperties` + record로 묶습니다. `@Value` 흩뿌리지 않습니다.
  ```java
  @ConfigurationProperties("order")
  public record OrderProperties(Duration pendingTimeout) {}
  ```
- 비밀 값은 `${ENV_NAME}`로만 받습니다. `application.yml`에 실제 키를 적지 않습니다. 개인 설정은 `application-local.yml`(git 제외).
- 프로필: 기본(로컬 IDE) / `docker` / `test`. 프로필별 파일은 차이가 있을 때만 만듭니다.

---

## 7. DB 마이그레이션 (Flyway)

- 위치: `<서비스>/src/main/resources/db/migration/`
- 이름: `V{번호}__{설명_snake_case}.sql` — 예: `V1__init.sql`, `V2__seed_customers.sql`, `V3__add_order_retry_count.sql`
- **머지된 마이그레이션 파일은 절대 수정하지 않습니다.** 바꿀 게 있으면 새 버전을 추가합니다. (수정하면 상대방 DB에서 checksum 오류)
- 두 사람이 같은 서비스에 동시에 마이그레이션을 추가할 일은 담당 분리로 거의 없지만, 번호가 겹치면 나중에 머지하는 쪽이 번호를 올립니다.
- `docs/ddl/`의 SQL과 내용을 맞춥니다. 스키마가 바뀌면 [02](02-erd.md)도 같은 PR에서 고칩니다.

---

## 8. 테스트

```java
class OrderTest {

    @Test
    void 확정된_주문만_출고할_수_있다() {
        // given
        Order order = OrderFixtures.pending();

        // when & then
        assertThatThrownBy(() -> order.ship(NOW))
                .isInstanceOf(InvalidStateTransitionException.class);
    }
}
```

| 항목 | 규칙 |
|---|---|
| 클래스 이름 | 단위: `{대상}Test` / DB·Kafka 포함: `{대상}IntegrationTest` |
| 메서드 이름 | **한글 문장**, 밑줄로 띄어쓰기. 무엇이 보장되는지 드러나게 |
| 본문 | `// given`, `// when`, `// then` 주석으로 구분 |
| 단언 | AssertJ만 (`assertThat`). JUnit `assertEquals` 쓰지 않음 |
| 비동기 | `Thread.sleep` 금지, Awaitility `await().atMost(...)` |
| 외부 의존 | DB·Kafka는 Testcontainers ([13](13-testing.md) 2장), 다른 서비스 API는 WireMock, 이벤트는 `EventFixtures` |
| 테스트 데이터 | `{대상}Fixtures` 정적 메서드로 모음 (`OrderFixtures.pending()`) |
| 시간 | `Clock.fixed(...)` 주입 |

**무엇을 반드시 테스트하나**: 상태 전이 표 전체(단위), 동시성 시나리오([07](07-concurrency-idempotency.md)), 멱등성(같은 키·같은 이벤트 2회).

---

## 9. 주석

- **왜**를 적습니다. 무엇을 하는지는 코드가 말하게 합니다.
- 주석은 한국어로 씁니다. 식별자(클래스·메서드·변수 이름)는 영어로 씁니다.
- `common`의 public 클래스와 계약 타입(이벤트 payload, `ChatStreamSink` 등)은 Javadoc을 답니다.
- 문서와 연결되는 규칙은 문서 위치를 남깁니다: `// docs/07 4장: 잠금 순서 reservation → stock`
- `TODO`는 담당과 브랜치를 함께 적습니다: `// TODO(사람2, feat/14): JWT 검증`. 머지 전 남은 TODO는 PR 설명에 적습니다.

---

## 10. 프론트엔드 (Vue 3 + TypeScript)

| 항목 | 규칙 |
|---|---|
| 포맷 | Prettier: 세미콜론 없음, 작은따옴표, 한 줄 100자, 들여쓰기 2칸 |
| 컴포넌트 파일 | `PascalCase.vue`, 두 단어 이상 (`ActionCard.vue`, `OrderTable.vue`). 화면은 `{이름}View.vue` |
| 문법 | `<script setup lang="ts">` + Composition API만. Options API 쓰지 않음 |
| props·emits | 타입 기반 선언 `defineProps<{ card: ActionCard }>()`, `defineEmits<{ ... }>()` |
| 타입 | `any` 금지 (ESLint 에러). API 타입은 **`api/types.ts` 한 곳**에, [06](06-api-spec.md)과 1:1 |
| API 호출 | 컴포넌트에서 axios를 직접 쓰지 않고 `api/{대상}.ts` 함수를 거침 |
| 상태 | Pinia setup store, 이름 `use{대상}Store` (`useChatStore`), 파일 `stores/{대상}.ts` |
| 스타일 | `<style scoped>`. 전역 스타일은 `src/styles/`에만 |
| 색·글자 크기·둥글기·간격 | hex·rem 을 직접 쓰지 않고 [`styles/tokens.css`](../frontend/src/styles/tokens.css) 변수(`var(--color-text-muted)`, `var(--text-sm)`, `var(--space-3)`)를 씀. 글자 색은 대비 4.5:1 이상, 입력칸 테두리는 3:1 이상 |
| 아이콘 | 글자 기호(✓ ✕ ⚠) 대신 `components/common/AppIcon.vue` SVG. 꾸밈용은 `aria-hidden` |
| 상태 표시 | 오류·불러오는 중·빈 목록은 `components/common/StatusNote.vue` (`kind="error"` 는 `role=alert`). 색만으로 뜻을 전하지 않고 아이콘이나 글자를 함께 둠 |
| 이름 | 변수·함수 camelCase, 컴포넌트 PascalCase, 상수 UPPER_SNAKE_CASE, 이벤트 핸들러 `on{동작}` (`onConfirm`) |
| 화면 문구 | 한국어. 서버 에러는 응답의 `message`를 그대로 보여 줌 |

---

## 11. PR 전에

- [ ] `./gradlew build` 통과 (포맷·테스트 포함)
- [ ] 프론트를 고쳤다면 `npm run lint && npm run format:check && npm run build`
- [ ] 이 문서의 금지 사항: 엔티티 `@Setter`·`@Data`, 엔티티 응답 노출, 컨트롤러·리스너의 Repository 직접 호출, `Instant.now()` 직접 호출, `System.out`
- [ ] [07](07-concurrency-idempotency.md) 11장 체크리스트 (락, 멱등성, inbox, outbox)
- [ ] 계약(04·06)·스키마(02) 변경 시 문서 같이 수정 + [README](README.md) 변경 이력

---

## 12. 커밋·PR 규칙

### 12.1 핵심: PR 제목이 곧 develop의 커밋 메시지

`develop`에는 **Squash merge**로 들어갑니다. 브랜치 안의 커밋 여러 개가 하나로 합쳐지고, 그 커밋 메시지는 **PR 제목 + PR 번호**가 됩니다.

```
브랜치 안 (느슨하게 OK)                 develop (규칙 엄격)
  wip: 주문 엔티티                 ┐
  테스트 추가                      ├─►  feat(order): 주문 등록 API 추가 (#7)
  리뷰 반영                        ┘
```

| 대상 | 규칙 수준 | 검사 |
|---|---|---|
| **PR 제목** | **엄격** (12.2 형식) | GitHub Action이 검사, 틀리면 머지 불가 |
| **PR 본문** | **엄격** (12.4 형식) | GitHub Action이 필수 칸 검사 |
| 브랜치 안 작업 커밋 | 느슨 (무엇을 했는지 알아볼 수만 있으면 됨) | 없음 |
| `main`·`develop` 직접 커밋 | 금지 (release 머지·태그 제외) | 브랜치 보호 |

### 12.2 PR 제목(= 커밋 메시지) 형식

```
type(scope): 요약
type(scope)!: 요약        ← 계약을 깨는 변경
```

**type**

| type | 언제 | 예 |
|---|---|---|
| `feat` | 백엔드 기능 추가·변경 (동작이 달라짐) | `feat(order): 주문 출고 API 추가` |
| `fe` | 프론트 화면·기능 (scope 생략) | `fe: 확인 카드 남은 시간 표시` |
| `fix` | 버그 수정 (의도와 다르게 동작하던 것을 고침) | `fix(stock): 동시 예약 시 가용 재고 음수 방지` |
| `refactor` | **동작이 그대로인** 구조 변경 (테스트 변경 없이 통과해야 함) | `refactor(order): 상태 전이 검사를 엔티티로 이동` |
| `test` | 테스트만 추가·수정 | `test(stock): 예약 동시성 테스트 추가` |
| `docs` | 문서만 | `docs: 이벤트 계약에 retryCount 필드 추가` |
| `chore` | 빌드·설정·인프라·의존성 | `chore(infra): kafka-ui 포트 변경` |

> `fix` vs `refactor` 헷갈리면: **사용자(운영자·다른 서비스)가 보는 결과가 바뀌면 `fix`/`feat`, 안 바뀌면 `refactor`.**

**scope**: `order` `stock` `noti` `agent` `proj` `gw` `sim` `common` `infra` (생략 가능)

- 여러 모듈을 건드리면 **주된 모듈 하나**를 씁니다. 정말 전체에 걸친 변경(이름 변경, 버전 올림)이면 생략합니다: `chore: Spring Boot 3.5.8로 올림`
- `common` 변경은 기능 PR에 섞지 않으므로([12](12-branch-plan.md) 2장) 대부분 `feat(common)`, `chore(common)`으로 따로 올라옵니다.

**요약**

| 규칙 | 좋은 예 | 나쁜 예 |
|---|---|---|
| 한국어, 명사형 종결 ("~ 추가", "~ 수정", "~ 방지") | `주문 취소 API 추가` | `주문 취소 API를 추가했습니다.` |
| 50자 이내, 마침표 없음 | `재처리 시 retryCount 증가` | `재처리 시 retryCount 증가.` |
| **무엇이 달라지는지** 쓰기 (어떻게가 아니라) | `타임아웃 주문의 예약 해제` | `OrderTimeoutScheduler 수정` |
| 하나의 PR = 하나의 요약. "및", "그리고"가 필요하면 PR을 쪼갬 | `알림 SSE 재연결 시 누락분 전송` | `알림 SSE 추가 및 주문 버그 수정` |

**`!` (계약을 깨는 변경)**

이벤트 계약([04](04-event-contract.md))·API 명세([06](06-api-spec.md))·공통 모듈의 public 타입을 **기존 사용처가 깨지게** 바꾸면 type 뒤에 `!`를 붙입니다. 상대방이 제목만 보고 "내 코드도 확인해야 한다"는 것을 알 수 있게 하기 위해서입니다.

```
feat(order)!: OrderCancelled 페이로드에 previousStatus 필수화
feat(common)!: EventEnvelope.payloadAs 시그니처 변경
```

필드 **추가**처럼 호환되는 변경([04](04-event-contract.md) 호환성 규칙)에는 붙이지 않습니다.

### 12.3 브랜치 안 작업 커밋

- 형식 자유. 다만 나중에 내가 봐도 알 수 있게: `주문 엔티티 상태 전이`, `리뷰 반영: 락 타임아웃 3초`
- 커밋을 잘게 나누는 것을 권장합니다. 리뷰어가 커밋 단위로 볼 수 있습니다.
- 리뷰가 시작된 뒤에는 **force push 하지 않습니다.** (리뷰어가 본 위치를 잃음) 리뷰 반영은 커밋을 추가합니다. `develop` rebase가 필요하면 리뷰어에게 한마디 남깁니다.

### 12.4 PR 본문 형식

템플릿([.github/pull_request_template.md](../.github/pull_request_template.md))이 자동으로 채워집니다. **`(필수)` 칸을 비워 두면 PR 검사 Action이 실패**합니다. 검사 내용은 12.7.

| 칸 | 필수 | 무엇을 쓰나 |
|---|---|---|
| **브랜치 / 관련 문서** | ✅ | 12번 문서의 브랜치 번호, 근거가 되는 문서 장 (`docs/07 3장`) |
| **왜** | ✅ | 이 변경이 필요한 이유 한두 줄. 브랜치 계획 항목이면 그 항목 이름으로 충분 |
| **변경 내용** | ✅ | 무엇이 달라졌는지 목록. 파일 목록이 아니라 **동작 단위** |
| **확인 방법** | ✅ | 리뷰어가 **그대로 따라 할 수 있는** 명령이나 절차. 자동 테스트 이름 또는 curl |
| **상대 작업에 주는 영향** | ✅ | 계약·공통 모듈·DB 스키마·설정·포트 변경 여부. 없으면 `없음`이라고 적음 |
| 리뷰어가 특히 봐 줄 곳 | 권장 | 자신 없는 부분, 고민한 선택지. 리뷰 시간을 줄여 줌 |
| 스크린샷 | 화면 변경 시 | 바뀐 화면 캡처 (전/후) |
| 남은 일 | 해당 시 | 이번 PR에서 일부러 뺀 것, 남긴 TODO와 이어질 브랜치 |
| 체크리스트 | ✅ | 템플릿 항목 체크. 해당 없으면 ~~취소선~~ 대신 `N/A` 표기 |

**좋은 예**

````markdown
## 브랜치 / 관련 문서
- 브랜치: feat/12-order-commands
- 문서: docs/07 3장(비관적 락), docs/06 3장(주문 API)

## 왜
브랜치 계획 12번. 운영자가 확정된 주문을 출고·취소·재처리할 수 있어야 Saga 체크포인트(15)를 진행할 수 있음.

## 변경 내용
- `POST /orders/{id}/ship`: CONFIRMED → SHIPPED, OrderShipped 발행
- `POST /orders/{id}/cancel`: PENDING·STOCK_SHORT·CONFIRMED → CANCELLED, OrderCancelled(previousStatus) 발행
- `POST /orders/{id}/retry`: STOCK_SHORT → PENDING, retryCount +1
- 세 API 모두 `findByIdForUpdate`(3초 락 타임아웃) + 멱등성 키

## 확인 방법
- 자동: `./gradlew :order-service:test --tests "*OrderCommandServiceTest"`
  - `같은_주문_출고와_취소가_동시에_오면_하나만_성공한다` 포함
- 수동:
  ```bash
  curl -X POST localhost:8081/orders/1/ship -H "Idempotency-Key: $(uuidgen)" -H "X-Operator-Id: 1"
  ```

## 상대 작업에 주는 영향
- 이벤트: OrderShipped, OrderCancelled 실제 발행 시작 → 재고 측 13번(출고 차감, 해제)에서 수신 가능
- 계약 변경: 없음 (04 문서 그대로)

## 리뷰어가 특히 봐 줄 곳
- `cancel()`에서 STOCK_SHORT 취소 시에도 OrderCancelled를 보내는데, 재고 측에서 예약이 없으면 방어행을 만드는 흐름(07 4장)과 맞는지

## 남은 일
- 타임아웃 취소는 16번에서

## 체크리스트 (필수)
- [x] `./gradlew build` 통과
- [ ] 프론트 변경 시 `npm run lint && npm run format:check` N/A
- [x] ...
````

(실제 PR에서는 제목 옆 `(필수)` 표시가 템플릿에 그대로 붙어 있습니다. 지우지 않아도 됩니다.)

**나쁜 예**: `변경 내용: 주문 기능 추가` / `확인 방법: 테스트함` / 영향 칸 비움

### 12.5 PR 크기와 수명

| 항목 | 기준 |
|---|---|
| 크기 | 변경 **400줄 안팎**(테스트·마이그레이션 제외) 넘으면 쪼갬 → `feat/22a-...`, `feat/22b-...` |
| 수명 | 브랜치 3일 이내 ([12](12-branch-plan.md) 2장) |
| 초안 | 방향을 먼저 확인받고 싶으면 **Draft PR**로 일찍 올림. 제목 검사는 Draft에서도 돌지만 리뷰 요청은 Ready 전환 후 |
| 섞지 않기 | 포맷만 바꾸는 변경, 공통 모듈 변경, 기능 변경을 한 PR에 섞지 않음 |

### 12.6 리뷰와 머지

| 항목 | 규칙 |
|---|---|
| 리뷰어 | 상대방 1명 (CODEOWNERS가 자동 지정). **당일 리뷰** |
| 코멘트 머리말 | 의도를 붙여서 남김: `[필수]` 머지 전 반드시 수정 / `[제안]` 작성자 판단 / `[질문]` 이해 확인 / `[칭찬]` |
| 승인 조건 | `[필수]` 코멘트가 모두 해결 + CI 통과 |
| 머지 | **작성자가** 승인 후 직접 Squash merge. 이때 커밋 제목이 PR 제목과 같은지 확인 |
| 머지 후 | 원격 브랜치 삭제 (GitHub 설정에서 자동 삭제 켜 둠) |
| 대화 해결 | 코멘트를 단 사람이 Resolve. 작성자는 반영 커밋 링크로 답함 |

### 12.7 자동 검사 (GitHub Actions)

| 워크플로 | 언제 | 검사 내용 |
|---|---|---|
| [`pr-check.yml`](../.github/workflows/pr-check.yml) | PR 열기·제목/본문 수정·푸시 | **제목**: `type(scope)!: 요약` 형식, 허용된 type·scope, 요약 50자 이내, 마침표 없음, "~습니다/~함"으로 끝나지 않음<br>**본문**: `(필수)` 칸 6개가 있고 비어 있지 않음, `- 브랜치:` 값 있음, 체크리스트 미체크 항목 없음(해당 없으면 `N/A`) · `release/*` 브랜치는 본문 검사 생략 |
| [`ci.yml`](../.github/workflows/ci.yml) | PR, develop·main 푸시 | 백엔드 `./gradlew build`(테스트 + Spotless), 프론트 `lint` → `format:check` → `build` |

- 검사 규칙은 [`.github/scripts/check-pr.js`](../.github/scripts/check-pr.js) 한 파일에 있습니다. type·scope를 추가하면 **이 문서와 스크립트를 같은 PR에서** 고칩니다.
- 제목이나 본문을 고치면 PR 검사가 자동으로 다시 돕니다. 커밋을 새로 올릴 필요 없습니다.
- **머지 차단은 GitHub 설정이 필요합니다**: Settings → Branches → `develop` 규칙 → "Require status checks to pass" 에 `PR 형식 검사 / pr-format`, `CI / backend`, `CI / frontend` 추가 + "Require a pull request before merging"(승인 1). 설정 → General → "Allow squash merging"만 켜고, 기본 메시지를 "Pull request title"로, "Automatically delete head branches" 켬.
