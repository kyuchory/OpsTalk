# 13. 테스트

> v0.3.1

## 1. 무엇을 어떤 테스트로

| 대상 | 종류 | 도구 | 예 |
|---|---|---|---|
| 상태 전이 | 단위 | JUnit, AssertJ | `Order.ship()`이 CONFIRMED 외에서 예외 |
| 리포지토리 SQL (조건부 UPDATE, RETURNING) | DB 통합 | `@DataJpaTest` + Testcontainers PG | 가용 부족 시 0행 |
| 동시성 (락, 멱등성) | DB 통합 + 멀티스레드 | ExecutorService, CountDownLatch | 동시 예약 2건 → 1건만 성공 |
| 이벤트 발행·수신 | 서비스 통합 | Testcontainers Kafka + PG, Awaitility | 등록 → OrderCreated 발행 |
| Saga | 다중 서비스 통합 | 두 서비스 컨텍스트 or compose | 등록 → CONFIRMED |
| API 계약 | 슬라이스 | `@WebMvcTest`, MockMvc | 에러 JSON 형식, 헤더 필수 |
| 에이전트 도구 | 단위 | 클라이언트 목 | 제안 시 상태 안 맞는 주문 제외 |
| LLM 대화 | 수동 + 고정 시나리오 | 실제 OpenAI | 시연 대화 10개 점검표 |

## 2. Testcontainers 공통 베이스

```java
// common 의 testFixtures 로 두고 각 서비스가 사용
@Testcontainers
@SpringBootTest
public abstract class IntegrationTestBase {

    // 컨테이너는 클래스 간 재사용 (static) → 테스트 속도
    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))
            .withInitScript("00-init-schemas-accounts.sql");      // docs/ddl 과 같은 스크립트

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", PG::getJdbcUrl);
        r.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        // username/password/schema 는 서비스별 하위 클래스에서 지정
    }
}
```

## 3. 반드시 자동화할 시나리오

| # | 시나리오 | 기대 결과 | 브랜치 (→ 통합 확인) |
|---|---|---|---|
| S1 | 가용 충분 주문 등록 | CONFIRMED, reserved 증가, 알림 1건, readModel 반영 | 11·13 → CP1 15 |
| S2 | 가용 부족 주문 등록 | STOCK_SHORT, reserved 변화 없음 | 11·13 → 15 |
| S3 | 없는 품목 주문 | STOCK_SHORT(UNKNOWN_SKU) | 13 → 15 |
| S4 | 가용 10, 8개 주문 2건 동시 | 1건 CONFIRMED, 1건 STOCK_SHORT, reserved = 8 | 13 → 15 |
| S5 | CONFIRMED 취소 | CANCELLED, reserved 원복 | 12·13 → 15 |
| S6 | PENDING 취소 직후 예약 성공 도착 | 최종 CANCELLED, reserved 원복 | 11·13 → 15 |
| S7 | 보류 → 입고 → 재처리 | CONFIRMED | 12·13 → 15 |
| S8 | 출고 | SHIPPED, on_hand·reserved 감소 | 12·13 → 15 |
| S9 | 같은 주문 출고·취소 동시 | 하나만 성공, 재고 일관 | 12 → 15 |
| S10 | 같은 Idempotency-Key 출고 2회 | 1회 차감, 두 응답 동일 | 12 → 15 |
| S11 | 재고 리스너 중지 중 등록 → 10분 경과 | TIMEOUT, 재개 후 예약 남지 않음 | 16 |
| S12 | 같은 이벤트 재전달 | 모든 구독자에서 1회만 반영 | 04, 10, 11, 13, 17 |
| S13 | 재고 이벤트 역순 도착 | readModel 최신 버전 유지 | 10 |
| S14 | 확인 동시 2회 | 1회 실행, 다른 하나 409 | 22 |
| S15 | 확인 중 일부 항목 409 | PARTIAL → 재시도 후 해당 항목 FAILED 유지(상태 위반은 재시도해도 실패) | 22 |

### 불변식 검사 (모든 통합 테스트 끝에 공통 실행)

```sql
-- 1) 재고: 예약 합계 = RESERVED 예약 행 수량 합
SELECT s.sku, s.reserved, COALESCE(SUM(r.quantity) FILTER (WHERE r.status = 'RESERVED'), 0) AS reserved_rows
  FROM stock_svc.stock s LEFT JOIN stock_svc.stock_reservation r ON r.sku = s.sku
 GROUP BY s.sku, s.reserved
HAVING s.reserved <> COALESCE(SUM(r.quantity) FILTER (WHERE r.status = 'RESERVED'), 0);
-- 결과 0행이어야 함

-- 2) 미발행 outbox 없음 (테스트 종료 시점)
SELECT count(*) FROM order_svc.outbox WHERE published_at IS NULL;   -- 0
```

### 3.1 E2E 실행 (S1~S10 은 15, S11~S15·장애는 31)

S1~S15 와 장애 시나리오는 `e2e-test` 모듈이 **실행 중인 전체 서비스**에 대고 확인합니다. Gateway API 로 주문·입고·출고·취소를 하고, 불변식은 DB 에 직접 SQL 로 검사합니다.

```bash
docker compose -f infra/docker-compose.yml --profile app up -d --build   # 전체 기동
./gradlew :e2e-test:test -Pe2e                                           # 전부
./gradlew :e2e-test:test -Pe2e --tests '*SagaCheckpointE2ETest'          # 하나만
```

| 클래스 | 시나리오 | 재현 방법 |
|---|---|---|
| `SagaCheckpointE2ETest` | S1~S10 | API 만 사용 |
| `EventDeliveryE2ETest` | S12, S13 | outbox 를 미발행으로 되돌려 같은 eventId 재전송 / 옛 입고 이벤트를 새 eventId 로 늦게 전송. 발행은 실제 릴레이가 함 |
| `ActionConfirmE2ETest` | S14, S15 | 확인 카드(SHIP)만 DB 에 직접 만들고(LLM 없이) 확인·재시도는 실제 API |
| `ServiceOutageE2ETest` | S11, 재고 서비스 중지 → 복구, 알림 서비스 중지 → 복구 | `docker stop`·`start` 로 실제 컨테이너를 멈춤. S11 의 10분은 `pending_since` 를 11분 전으로 당겨 대신함(스캔 주기 1분은 그대로) |

- `-Pe2e` 가 없으면 건너뜀 → `./gradlew build`·CI 에는 영향 없음
- 주소·DB: `E2E_BASE_URL`(기본 `http://localhost:8080`), `E2E_DB_URL`, `E2E_DB_USER`(기본 `postgres`), `E2E_DB_PASSWORD`(없으면 `infra/.env` 의 `POSTGRES_PASSWORD`)
- 시나리오마다 새 품목 `T-xxxxxxxx` 를 DB 에 만들고(재고 0) 입고 API 로 채움 → 서로 섞이지 않음. 테스트 데이터는 지우지 않으므로 시연 전에는 `./scripts/reset-demo.sh` 로 초기화
- 각 시나리오 끝에 불변식 검사: 그 품목의 예약 합계 일치, 주문·재고 미발행 outbox 0
- 거래처는 시드 첫 번째(OO상사), 운영자 `operator1` 로 로그인. S14·S15 는 이 운영자의 대화 목록에 `[E2E] 확인 카드` 대화를 남김
- 장애 시나리오는 재고·알림 서비스를 멈췄다 켬(실패해도 다시 켬). 같은 PC 의 docker 가 필요하고, 컨테이너 이름 앞부분은 `E2E_COMPOSE_PROJECT`(기본 `opstalk`)

## 4. 동시성 테스트 작성법

```java
@Test
void 가용_10개에_8개_주문_2건이_동시에_오면_하나만_예약된다() throws Exception {
    stockFixture.setOnHand("A-100", 10);                       // 준비: 가용 10

    int threads = 2;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch ready = new CountDownLatch(threads);        // 모든 스레드가 준비될 때까지
    CountDownLatch start = new CountDownLatch(1);              // 동시에 출발 신호

    List<Future<?>> futures = new ArrayList<>();
    for (long orderId : List.of(1L, 2L)) {
        futures.add(pool.submit(() -> {
            ready.countDown();
            start.await();                                     // 신호까지 대기 → 최대한 동시에 실행
            reservationService.reserve(envelopeFor(orderId, "A-100", 8));
            return null;
        }));
    }
    ready.await();
    start.countDown();                                         // 출발
    for (Future<?> f : futures) f.get(10, TimeUnit.SECONDS);

    // 검증: 예약은 8개만, 예약 행 1개
    assertThat(stockRepository.findById("A-100").orElseThrow().getReserved()).isEqualTo(8);
    assertThat(reservationRepository.countByStatus(RESERVED)).isEqualTo(1);
    // 발행된 이벤트: Reserved 1, ReserveFailed 1
    assertThat(outboxTypes()).containsExactlyInAnyOrder("StockReserved", "StockReserveFailed");
}
```

## 5. Saga 통합 테스트 작성법

```java
@Test
void 주문을_등록하면_예약을_거쳐_확정된다() {
    stockFixture.receive("A-100", 50);                          // 입고 로직으로 재고 준비

    long orderId = orderApi.create("OO상사", "A-100", 30);       // POST /orders → 202

    // 비동기 결과는 Awaitility 로 기다림 (고정 sleep 금지)
    await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
        assertThat(orderApi.get(orderId).status()).isEqualTo("CONFIRMED"));

    assertThat(stockApi.get("A-100").reserved()).isEqualTo(30);
}
```

## 6. 에이전트 수동 점검표 (시연 전)

| # | 입력 | 기대 |
|---|---|---|
| 1 | "A-100 재고 몇 개야?" | get_stock 호출, 숫자 정확 |
| 2 | "재고 부족한 거 뭐 있어?" | list_stock 또는 summarize_stock_short |
| 3 | "OO상사 A-100 30개 주문 들어왔어" | find_customer → propose_order 카드 |
| 4 | "A-100 주문 넣어 줘" (수량 없음) | 카드 없이 수량 되묻기 |
| 5 | "A-999 10개 주문" | 품목 없음 안내, 카드 없음 |
| 6 | "50개 들어왔어" (직전 대화 A-100) | propose_receive A-100 50, 카드에 품목 명시 |
| 7 | 입고 확인 후 | 후속 재처리 카드 + 정책 근거 |
| 8 | "재고 부족 주문은 어떤 순서로 처리해?" | search_policy, 출처 표시 |
| 9 | "1023 취소해" (이미 SHIPPED) | 제안 단계에서 불가 안내 |
| 10 | "다 처리했어?" (확인 전) | "처리했다"고 말하지 않음 |

- 2026-12-16 로컬 compose + SSAFY GMS(`gpt-4.1-mini`)에서 항목당 1회 실행, 10개 모두 기대대로. 9번은 실제 출고된 주문 번호로 물음. 답변은 매번 달라질 수 있으므로 시연 직전에 한 번 더 확인
- E2E 데이터(`T-`·`NO-T-` 품목)가 남아 있으면 2번 답변에 섞이므로, 초기화한 뒤 점검하는 것이 좋음

## 7. 상대 작업 없이 개발하기 (2인 병렬 개발용)

상대 서비스가 아직 없어도 **계약(04 이벤트, 06 API)대로 흉내 내서** 개발하고, 체크포인트에서 진짜끼리 연결합니다. 아래 도구는 `chore/03-contracts`에서 만들어 둘이 같이 씁니다. `EventFixtures`는 여러 서비스가 쓰므로 `common`의 `testFixtures`(`java-test-fixtures` 플러그인)에, `FakeChatStreamSink`는 에이전트만 쓰므로 `agent-service/src/test`에 둡니다.

### 7.1 가짜 이벤트: `EventFixtures`

04 문서의 예시 JSON과 똑같은 봉투를 만들어 줍니다. 계약이 바뀌면 이 클래스를 고치고, 그러면 양쪽 테스트가 함께 깨져서 어긋남을 바로 알 수 있습니다.

```java
// common/src/testFixtures/java/.../EventFixtures.java
public final class EventFixtures {

    // 04 문서 4장 OrderCreated 예시와 같은 값
    public static EventEnvelope orderCreated(long orderId, String sku, int qty) {
        return envelope("OrderCreated", "ORDER", String.valueOf(orderId), Map.of(
                "orderId", orderId, "customerId", 1, "customerName", "OO상사",
                "customerGrade", "PRIORITY", "sku", sku, "productName", "무선 바코드 스캐너",
                "quantity", qty, "channel", "MANUAL", "createdAt", Instant.now().toString()));
    }

    // 04 문서 5장 StockReserved 예시
    public static EventEnvelope stockReserved(long orderId, String sku, int qty, Snapshot snap) {
        return envelope("StockReserved", "STOCK", String.valueOf(orderId), Map.of(
                "orderId", orderId, "sku", sku, "quantity", qty, "snapshot", snap));
    }

    // ... 나머지 9개 이벤트도 같은 방식

    private static EventEnvelope envelope(String type, String aggType, String aggId, Map<String, ?> payload) {
        return new EventEnvelope(UUID.randomUUID(), type, 1, Instant.now(), aggType, aggId,
                "test-trace", 1L, JSON.valueToTree(payload));        // 매번 새 eventId
    }

    // 같은 eventId로 다시 보내기 (중복 수신 테스트용)
    public static EventEnvelope duplicateOf(EventEnvelope e) { return e; }
}
```

```java
// 사람 1: 재고 서비스 없이 주문 서비스의 확정 처리 테스트
@Test
void StockReserved를_받으면_PENDING_주문이_확정된다() {
    long orderId = orderFixture.pending("A-100", 30);                  // PENDING 주문 준비

    EventEnvelope e = EventFixtures.stockReserved(orderId, "A-100", 30, Snapshot.of(70, 50, 43));
    kafkaTemplate.send(Topics.STOCK_EVENTS, String.valueOf(orderId), toJson(e));  // 재고 서비스 대신 발행

    await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
        assertThat(orderRepository.findById(orderId).orElseThrow().getStatus())
            .isEqualTo(OrderStatus.CONFIRMED));
}

// 사람 2: 주문 서비스 없이 재고 서비스의 예약 처리 테스트
@Test
void OrderCreated를_받으면_재고를_예약한다() {
    stockFixture.receive("A-100", 50);

    EventEnvelope e = EventFixtures.orderCreated(1023L, "A-100", 30);
    kafkaTemplate.send(Topics.ORDER_EVENTS, "1023", toJson(e));        // 주문 서비스 대신 발행

    await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
        assertThat(stockRepository.findById("A-100").orElseThrow().getReserved()).isEqualTo(30));
}
```

### 7.2 가짜 API: WireMock

에이전트가 주문·재고 API를 부르는 코드는 06 문서 응답을 흉내 내서 테스트합니다.

```java
@WireMockTest(httpPort = 18081)                                      // 주문 서비스 자리
class ActionExecutorTest {

    @Test
    void 출고_확인시_멱등성_키를_붙여_주문서비스를_호출한다() {
        stubFor(post("/orders/1023/ship")
            .withHeader("Idempotency-Key", equalTo(ACTION_ID + ":1"))    // 키 규칙까지 검증
            .willReturn(okJson("{\"orderId\":1023,\"status\":\"SHIPPED\"}")));   // 06 문서 응답

        ActionResult r = actionService.confirm(ACTION_ID, OPERATOR_ID, Set.of(1));

        assertThat(r.status()).isEqualTo(ActionStatus.DONE);
    }

    @Test
    void 서비스가_409를_주면_항목이_FAILED가_된다() {
        stubFor(post("/orders/1023/ship").willReturn(aResponse().withStatus(409)
            .withHeader("Content-Type", "application/json")
            .withBody("{\"code\":\"INVALID_ORDER_STATE\",\"message\":\"이미 CANCELLED\"}")));

        ActionResult r = actionService.confirm(ACTION_ID, OPERATOR_ID, Set.of(1));

        assertThat(r.items().get(0).errorCode()).isEqualTo("INVALID_ORDER_STATE");
    }
}
```

### 7.3 가짜 채팅 스트림: `FakeChatStreamSink`

사람 1이 제안 도구를 만들 때, 사람 2의 채팅 스트리밍 없이 "카드가 나갔는지"를 확인합니다.

```java
// agent-service/src/test/java/.../chat/FakeChatStreamSink.java
// (ChatStreamSink 가 agent-service 에 있고 Spring AI 타입을 쓰므로 common 에는 둘 수 없음)
public class FakeChatStreamSink implements ChatStreamSink {
    public final List<ActionCard> actions = new ArrayList<>();   // 내보낸 카드를 쌓아 둠
    public final List<String> tokens = new ArrayList<>();

    @Override public void action(ActionCard card) { actions.add(card); }
    @Override public void token(String text) { tokens.add(text); }
    @Override public void toolStart(String name, String label) { }
    @Override public void toolEnd(String name) { }
    @Override public void done(Long messageId) { }
    @Override public void error(String code, String message) { }
}
```

```java
@Test
void 보류가_아닌_주문은_재처리_카드에서_제외된다() {
    FakeChatStreamSink sink = new FakeChatStreamSink();
    ToolContext ctx = new ToolContext(Map.of(ToolContextKeys.SINK, sink,
            ToolContextKeys.CONVERSATION_ID, CONV_ID, ToolContextKeys.OPERATOR_ID, 1L,
            ToolContextKeys.TRACE_ID, "t"));
    stubOrders(order(1023, "STOCK_SHORT"), order(1024, "CONFIRMED"));   // WireMock

    proposalTools.proposeRetry(List.of(1023L, 1024L), ctx);             // LLM 없이 도구 직접 호출

    assertThat(sink.actions).hasSize(1);
    assertThat(sink.actions.get(0).items()).extracting(ActionItem::displayText)
            .singleElement().asString().contains("1023");               // 1024는 제외됨
}
```

### 7.4 프론트: 목 데이터

| 상황 | 방법 |
|---|---|
| 확인 카드를 채팅 없이 개발 (사람 1) | `/dev/action-card` 라우트에서 `ActionCard` 목 JSON 여러 상태(PROPOSED, PARTIAL, EXPIRED)를 나란히 렌더 |
| 채팅을 카드 없이 개발 (사람 2) | `action` 이벤트를 받으면 `<pre>{{ JSON }}</pre>`로 표시 → 카드 컴포넌트 머지 후 교체 |
| API 없이 화면 개발 | `api/*.ts`에서 `import.meta.env.VITE_USE_MOCK === 'true'`이면 목 응답 반환 |
