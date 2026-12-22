# 12. 브랜치 계획 (사람별·주차별)

> v0.5.0

## 1. 분담 원칙

프론트·백엔드로 나누지 않고, **각자 맡은 기능을 백엔드부터 화면까지 끝까지 만듭니다.** 둘 다 Saga, 공통 인프라, 이벤트 소비자, AI, 화면, 인프라를 한 파트씩 경험하도록 나눴습니다.

| 경험 영역 | 사람 1 (주문 축) · **이민준** `@leeminjxun` | 사람 2 (재고 축) · **신규철** `@kyuchory` |
|---|---|---|
| Saga | 주문 서비스: Saga 시작, 상태 전이, 보상 시작, 타임아웃 | 재고 서비스: 예약, 보상 수행(해제), 출고 차감, 입고 |
| 공통 모듈 | Outbox, Inbox, Kafka 설정 | 에러 형식, traceId, 멱등성 키 |
| 이벤트 소비자 | 알림 서비스 + SSE | readModel 프로젝터 |
| AI | 확인 후 실행: 제안 도구, 확인 작업, 실행기, 후속 제안 | 채팅 루프·스트리밍, 조회 도구, RAG |
| 프론트 | 앱 뼈대, 알림 패널, 확인 카드, 주문 현황 | 로그인, 채팅, 재고 현황, 정책 문서 |
| 인프라·기타 | Docker Compose, Docker화 | Gateway + 인증, 시뮬레이터 |
| 동시성·멱등성 | 비관적 락, 낙관적 락, Outbox 릴레이 | 조건부 원자 UPDATE, API 멱등성 키, 버전 비교 덮어쓰기 |

## 2. 브랜치 규칙

```
main ─────────────────────────────────────────────●──  (v1.0.0)
develop ──●──●──●──●──●──●──●──●──●──●──●──●──●───●──  (통합, 항상 빌드 성공)
          ↑ 작업 브랜치: develop 에서 분기 → develop 으로 PR (Squash merge)
```

| 항목 | 규칙 |
|---|---|
| 이름 | `{type}/{NN}-{scope}` · type: `chore`, `feat`, `fe`, `test`, `fix`, `docs`, `refactor` · NN = 아래 표 순번 |
| 분기 | 항상 최신 `develop`에서 |
| PR | 리뷰 1명(상대방) + 빌드·테스트 통과. **상대 PR은 당일 리뷰** |
| 수명 | 3일 넘게 들고 있지 않음. 크면 쪼갬 (`feat/22a-...`, `feat/22b-...`) |
| 동기화 | 매일 작업 시작 전 `git fetch && git rebase origin/develop` |
| 커밋·PR | **PR 제목** `type(scope): 요약` = Squash 후 develop 커밋 메시지. 형식·PR 본문 규칙은 [14](14-code-convention.md) 12장 (Action이 검사) |
| 공통 모듈 | 기능 브랜치에 섞지 않고 작은 PR로 따로 |
| 계약 변경 | 04·06 문서 PR 먼저 → 상대 승인 → 코드 변경 |

### CODEOWNERS (`.github/CODEOWNERS` 또는 `.gitlab/CODEOWNERS`)

```
# 기본: 둘 다
*                                   @leeminjxun @kyuchory

# 사람 1
/order-service/                     @leeminjxun
/notification-service/              @leeminjxun
/infra/                             @leeminjxun
/common/**/outbox/                  @leeminjxun
/common/**/inbox/                   @leeminjxun
/common/**/kafka/                   @leeminjxun
/agent-service/**/action/           @leeminjxun
/agent-service/**/tools/ProposalTools.java  @leeminjxun
/frontend/src/components/layout/    @leeminjxun
/frontend/src/components/notification/ @leeminjxun
/frontend/src/components/action/    @leeminjxun

# 사람 2
/stock-service/                     @kyuchory
/readmodel-projector/               @kyuchory
/gateway/                           @kyuchory
/simulator/                         @kyuchory
/common/**/web/                     @kyuchory
/common/**/idempotency/             @kyuchory
/agent-service/**/chat/             @kyuchory
/agent-service/**/rag/              @kyuchory
/agent-service/**/readmodel/        @kyuchory
/frontend/src/components/chat/      @kyuchory

# 계약: 반드시 둘 다 리뷰
/docs/04-event-contract.md          @leeminjxun @kyuchory
/docs/06-api-spec.md                @leeminjxun @kyuchory
/common/**/event/                   @leeminjxun @kyuchory
/frontend/src/api/types.ts          @leeminjxun @kyuchory
```

사람 1 = 이민준 `@leeminjxun`, 사람 2 = 신규철 `@kyuchory`. 실제 파일은 [`.github/CODEOWNERS`](../.github/CODEOWNERS)입니다.

## 3. 주차별 한눈에 보기

| 주 | 사람 1 | 사람 2 | 같이 |
|---|---|---|---|
| **1** | 01 저장소 구성 · 02 인프라 · 04 Outbox·Inbox·Kafka 🔴 | 05 에러·traceId · 06 멱등성 🔴 | **03 계약 PR (첫날)** |
| **2** | 07 주문 API · 08 프론트 뼈대 | 09 재고 API · 10 readModel 프로젝터 | 공통 PR 상호 리뷰 |
| **3** | 11 주문 측 Saga 수신 · 12 취소·재처리·출고 API | 13 재고 측 Saga · 14 Gateway 인증 | **15 체크포인트 1: Saga 통합** |
| **4** | 16 타임아웃 · 17 알림+SSE · 18 알림 화면 | 19 로그인 화면 · 20 에이전트 채팅 · 21 조회 도구 | |
| **5** | 22 확인 후 실행 · 23 확인 카드 화면 | 24 RAG · 25 채팅 화면 | 22·20 경계 맞추기 (반나절) |
| **6** | 26 후속 제안 · 27 주문 현황 화면 · 28 Docker화 | 29 재고 현황·정책 화면 · 30 시뮬레이터 | **31 체크포인트 2: E2E** · 32 시연 준비 · release |

🔴 = 상대방이 다음 주에 이 작업을 기다림 (아래 4.1). **1주차 04·06은 최우선으로 머지합니다.**

**주차는 6주 기준 예시**입니다. 프로젝트 기간이 다르면 주 단위를 늘이거나 줄이되 순서와 체크포인트는 유지합니다.

## 4. 의존 관계

```mermaid
flowchart LR
  classDef p1 fill:#e7f0ff,stroke:#3b5bdb
  classDef p2 fill:#fff4e6,stroke:#e8590c
  classDef both fill:#ebfbee,stroke:#2b8a3e

  b01[01 repo-setup]:::p1 --> b02[02 infra]:::p1
  b01 --> b03[03 contracts]:::both
  b03 --> b04[04 outbox-inbox]:::p1
  b03 --> b05[05 common-web]:::p2
  b05 --> b06[06 idempotency]:::p2
  b04 --> b07[07 order-api]:::p1
  b06 --> b07
  b04 --> b09[09 stock-api]:::p2
  b06 --> b09
  b01 --> b08[08 fe-init]:::p1
  b04 --> b10[10 projector]:::p2
  b07 --> b11[11 order-saga]:::p1
  b07 --> b12[12 order-commands]:::p1
  b09 --> b13[13 stock-saga]:::p2
  b05 --> b14[14 gateway-auth]:::p2
  b11 --> b15[15 CP1 saga-integration]:::both
  b12 --> b15
  b13 --> b15
  b15 --> b16[16 order-timeout]:::p1
  b04 --> b17[17 notification-sse]:::p1
  b08 --> b18[18 fe-notifications]:::p1
  b17 --> b18
  b08 --> b19[19 fe-login]:::p2
  b14 --> b19
  b03 --> b20[20 agent-chat]:::p2
  b20 --> b21[21 agent-read-tools]:::p2
  b10 --> b21
  b20 --> b22[22 agent-actions]:::p1
  b22 --> b23[23 fe-action-card]:::p1
  b20 --> b24[24 agent-rag]:::p2
  b19 --> b25[25 fe-chat]:::p2
  b21 --> b25
  b22 --> b26[26 agent-followup]:::p1
  b24 --> b26
  b18 --> b27[27 fe-order-dashboard]:::p1
  b21 --> b27
  b02 --> b28[28 dockerize]:::p1
  b25 --> b29[29 fe-stock-policies]:::p2
  b24 --> b29
  b07 --> b30[30 simulator]:::p2
  b23 --> b31[31 CP2 e2e]:::both
  b25 --> b31
  b26 --> b31
  b28 --> b31
  b31 --> b32[32 demo-runbook]:::both
```

파랑 = 사람 1, 주황 = 사람 2, 초록 = 같이.

**상대 작업을 기다리지 않는 방법** ([13](13-testing.md) 7장)

| 상황 | 대신 쓰는 것 |
|---|---|
| 상대 서비스가 보낼 이벤트가 아직 없음 | `EventFixtures`로 04 문서 예시 이벤트를 테스트에서 직접 발행 |
| 상대 서비스 API가 아직 없음 | WireMock으로 06 문서 응답 흉내 |
| 에이전트 채팅 스트림이 아직 없음 (사람 1) | `FakeChatStreamSink` (받은 카드를 리스트에 쌓음) |
| 확인 카드 컴포넌트가 아직 없음 (사람 2) | 채팅 화면에 카드 자리만 두고 JSON 출력 |
| 채팅 화면이 아직 없음 (사람 1) | `/dev/action-card` 개발용 페이지에서 목 데이터로 카드 개발 |

### 4.1 상대 작업에 막히는 지점

위 의존 관계 중 **사람이 바뀌는 화살표만** 모았습니다. 내 작업이 늦으면 상대가 멈추는 곳입니다.

| 정도 | 뜻 |
|---|---|
| 🔴 막힘 | 대체 수단이 없음. 늦으면 상대 일정이 그대로 밀림 |
| 🟡 우회 가능 | 위 "기다리지 않는 방법"으로 개발은 진행 가능, 실제 연결만 나중에 |
| 🟢 여유 | 주차 간격이 커서 정상 진행이면 문제없음 |

**사람 2(신규철)가 늦으면 → 사람 1(이민준)이 기다림**

| 사람 2 작업 | → 사람 1 작업 | 주차 | 정도 | 이유 / 우회 |
|---|---|---|---|---|
| **06 멱등성** | **07 주문 API** | 1 → 2 | 🔴 | `POST /orders`가 `IdempotencyExecutor` 필수 |
| 20 에이전트 채팅 | 22 확인 후 실행 | 4 → 5 | 🟡 | `FakeChatStreamSink`로 제안 도구 개발 ([13](13-testing.md) 7.3) |
| 24 RAG | 26 후속 제안 | 5 → 6 | 🟡 | 정책 검색 결과를 고정 값으로 대체하고 개발, 24 머지 후 연결 |
| 21 조회 도구·views API | 27 주문 현황 화면 | 4 → 6 | 🟢 | 목 데이터로 화면 먼저 |

**사람 1(이민준)이 늦으면 → 사람 2(신규철)가 기다림**

| 사람 1 작업 | → 사람 2 작업 | 주차 | 정도 | 이유 / 우회 |
|---|---|---|---|---|
| **04 Outbox·Inbox** | **09 재고 API** | 1 → 2 | 🔴 | 입고 시 `StockReceived`를 `OutboxAppender`로 발행 |
| **04 Outbox·Inbox** | **10 프로젝터** | 1 → 2 | 🔴 | 이벤트 중복 제거에 `InboxGuard` 필요 |
| 08 프론트 뼈대 | 19 로그인 화면 | 2 → 4 | 🟢 | Vite·라우터 설정은 뼈대에 이미 있음 |
| 07 주문 API | 30 시뮬레이터 | 2 → 6 | 🟢 | 간격 4주 |

**가장 큰 병목: 1주차 04·06 → 2주차**

```
사람 1  04 Outbox·Inbox ──┬──► 사람 1  07 주문 API
                          ├──► 사람 2  09 재고 API
사람 2  05 → 06 멱등성 ───┤
                          └──► (04만) 사람 2  10 프로젝터
```

2주차 작업 4개 중 3개가 **상대방의** 1주차 작업을 기다립니다. 한 명만 늦어도 둘 다 밀리고, 3주차 체크포인트 1(Saga 통합)까지 그대로 이어집니다.
사람 1은 01·02가 뼈대에서 끝나 1주차 남은 일이 04 하나지만, 사람 2는 05 → 06을 **순서대로** 해야 해서 **06이 1주차의 가장 늦은 지점**입니다.

**대응**

1. **04·06은 1주차 최우선.** 공통 모듈 규칙대로 작은 PR로 먼저 올리고, 상대는 당일 리뷰합니다.
2. **2주차는 막히지 않는 부분부터.** 엔티티·Flyway·상태 전이·조회 API는 04·06 없이 시작합니다. 쓰기 API는 멱등성·이벤트 발행 없이 먼저 만들고, 04·06 머지 후 `IdempotencyExecutor`·`OutboxAppender`를 붙입니다.
3. **06이 늦어질 것 같으면 1주차 중간(수요일)에 공유합니다.** 사람 1이 05의 일부(예: `TraceIdFilter`)를 가져가는 식으로 다시 나눌 수 있습니다. (담당 구역이 바뀌므로 둘이 합의)
4. 🟡 항목은 처음부터 대체 수단으로 개발을 시작합니다. 상대 작업 머지를 기다렸다가 시작하지 않습니다.

## 5. 브랜치 상세

각 브랜치의 **완료 기준(DoD)을 모두 만족해야 PR**을 올립니다.

> **뼈대 커밋으로 미리 끝난 항목 (v0.3.1)**
> 저장소 첫 커밋(뼈대)에 01·02 전체와 08·14·28 일부가 들어가 있습니다. 아래 표시를 보고 남은 항목만 작업합니다.
> - ✅ = 뼈대에서 완료 · ◐ = 일부 완료(남은 일 표기)
> - 14(사람 2)의 라우트 설정은 사람 1이 뼈대에서 먼저 넣었습니다. 사람 2는 이 설정을 이어받아 인증 부분을 만듭니다.

---

### 1주차

#### `chore/01-repo-setup` · 사람 1 · 첫날 오전 · ✅ 뼈대
- [x] Gradle 멀티 모듈: common, gateway, order-service, stock-service, notification-service, agent-service, readmodel-projector, simulator
- [x] 루트 `build.gradle`: Java 21, Spring Boot 3.5·Spring Cloud 2025.0·Spring AI 1.0 BOM, 공통 의존성
- [x] 서비스별 `Application` 클래스, `application.yml` (포트 + DB·Kafka 로컬 기본값, [01](01-architecture.md) 2장)
- [x] **모든 서비스 항목을 지금 다 넣어 둠** (이후 `settings.gradle` 충돌 방지)
- [x] `.gitignore`, `.editorconfig`, `docs/`, PR 템플릿, CODEOWNERS (사람 1 `@leeminjxun`, 사람 2 `@kyuchory`)

**DoD**: `./gradlew build` 성공, 모든 서비스 빈 상태로 기동 → 확인함

#### `chore/03-contracts` · 같이 · 첫날 오후 (페어로 작성, 사람 1이 PR)
로직 없이 **두 사람이 공유하는 형식만** 담습니다.
- [x] `common/event`: `EventEnvelope`, `Topics`, `EventTypes`, `AggregateTypes`, `EventHeaders`, 이벤트별 payload record 11개, `Snapshot`
- [x] `common/event/type`: 페이로드 enum (`CustomerGrade`, `OrderChannel`, `OrderStatus`, `StockShortReason`, `CancelReason`) — 서비스 domain 도 이 enum 사용
- [x] `common/event`: `EnvelopeReader`(ConsumerRecord·JSON ↔ 봉투), `EventJson`(ISO 시간, 모르는 필드 무시), 자동 설정 — 양쪽 리스너·outbox 가 같이 씀
- [x] `common/web`: `ErrorCode` enum (06 문서 1.3 전부), `ErrorResponse` record
- [x] 계약 테스트: `EventContractTest`(04 예시 JSON ↔ record), `ErrorCodeContractTest`(06 1.3 표 ↔ enum), `ActionCardContractTest`(06 6장 ↔ ActionCard)
- [x] `frontend/src/api/types.ts` (06 문서와 1:1) — 재고·채팅 API 타입도 들어가므로 08 에서 이리로 옮김
- [x] `common` testFixtures: `EventFixtures` (04 문서 예시 JSON과 같은 이벤트 생성) — `common/build.gradle`에 `java-test-fixtures` 플러그인 추가, 사용하는 서비스는 `testImplementation testFixtures(project(':common'))`
- [x] `agent-service`: `ChatStreamSink` 인터페이스, `ToolContextKeys`, `ActionCard`·`ActionItem` record ([08](08-agent-ai.md) 11장)
- [x] **`agent-service/src/test`**: `FakeChatStreamSink` — `ChatStreamSink`가 agent-service에 있고 Spring AI 타입(`ToolContext`)을 쓰므로 common에는 둘 수 없음 (common은 agent-service를 참조하지 않음). 쓰는 곳도 agent-service 테스트뿐이라 testFixtures 불필요

**DoD**: 컴파일 성공, 둘 다 승인

#### `chore/02-infra-compose` · 사람 1 · ✅ 뼈대
- [x] `infra/docker-compose.yml`(postgres, kafka, kafka-init, kafka-ui), `00-init.sql`, `create-topics.sh`, `.env.example` ([11](11-infra-local.md))
- [x] `app` 프로필에 **모든 서비스 항목을 미리** 작성 (이미지 빌드도 뼈대에서 완료 → 28 참고)

**DoD**: `up -d` 후 토픽 2개, `order_user`로 `stock_svc` 접근 시 permission denied → 확인함

#### `feat/04-common-outbox-inbox` · 사람 1
- [x] `common/outbox`: `OutboxAppender`(MANDATORY, JDBC — JPA 엔티티 없음), `OutboxRelay`(SKIP LOCKED, 0.5초, 실패 시 break, 헤더 eventType·traceId), `OutboxCleanupScheduler`(7일 정리). `opstalk.outbox.enabled: true` 인 서비스(주문·재고)에만 등록
- [x] `common/inbox`: `InboxGuard.tryMarkProcessed` (ON CONFLICT DO NOTHING, MANDATORY)
- [x] `common/kafka`: 프로듀서(acks=all, idempotence)·컨슈머(수동 커밋, record 커밋, earliest) 기본값을 `KafkaDefaultsEnvironmentPostProcessor`로 · `DefaultErrorHandler`(1초×3)
- [x] 자동 설정 등록. 테이블은 각 서비스 Flyway 에 `ddl/common-tables.sql`의 outbox·processed_events 를 넣음 (07·09·10·17)
- [x] 테스트(Testcontainers PostgreSQL·Kafka): 롤백 시 미발행 / 커밋 시 발행 / 같은 eventId 두 번 → 한 번 처리 / Kafka 중단(컨테이너 pause) 중 쌓였다가 복구 후 순서대로 발행

**DoD**: 테스트 4개 통과 · [07](07-concurrency-idempotency.md) 6·8·9장

#### `feat/05-common-web` · 사람 2
- [x] `BusinessException` 계층, `GlobalExceptionHandler` (03에서 만든 `ErrorCode` 사용). 컨트롤러 밖 오류(필터·서블릿)도 `ErrorResponseController`가 같은 형식으로 응답
- [x] `TraceIdFilter`: `X-Trace-Id` 읽기/생성 → MDC → 응답 헤더 / `common.trace.TraceContext` (`open(traceId)`, `currentTraceId()`)
- [x] `OperatorContext`: `X-Operator-Id` → `current()`(없으면 null) / `require()`(없으면 401)
- [x] 로그 패턴에 traceId (시뮬레이터 포함 서블릿 서비스 전부. Gateway는 14에서 접근·에러 로그에)
- [x] 에러 코드 추가: `NOT_FOUND`(404, 없는 경로), `METHOD_NOT_ALLOWED`(405) — [06](06-api-spec.md) 1.3

**DoD**: 없는 경로 호출 시 공통 에러 JSON + traceId, 로그에 traceId

#### `feat/06-common-idempotency` · 사람 2
- [x] `IdempotencyExecutor`, `idempotency_record`, 24시간 정리(`IdempotencyCleaner`)
- [x] 예외: KeyRequired(400), KeyReused(422), InProgress(409, 첫 요청 대기가 `lock-timeout` 10초 초과)
- [x] 테스트: 순차 2회 → 업무 1회·같은 응답 / **동시 2회(스레드 2개) → 업무 1회** / 다른 본문 → 422 / 업무 예외 후 같은 키 → 재실행 (Testcontainers PostgreSQL, 테이블은 `ddl/common-tables.sql` 그대로 실행)
- 서비스 적용: 테이블이 생기는 브랜치(07 주문, 09 재고, 22 에이전트)에서 `application.yml`에 `opstalk.idempotency.enabled: true`

**DoD**: 테스트 4개 통과 · [07](07-concurrency-idempotency.md) 7장

---

### 2주차

#### `feat/07-order-api` · 사람 1 (07a 엔티티·조회 / 07b 등록으로 쪼갬)
`feat/07a-order-query`
- [x] Flyway V1(`ddl/order_svc.sql` + 공통 테이블), V2 거래처 시드(등급 포함)
- [x] `Order` 엔티티 + 상태 전이 메서드 전부 + **단위 테스트(03 문서 1장 표 전체)**
- [x] `findByIdForUpdate` (비관적 락, 3초: `SET LOCAL lock_timeout`, [07](07-concurrency-idempotency.md) 3장) + DB 테스트(대기 초과 시 약 3초 후 실패, 풀리면 최신 상태)
- [x] API: `GET /orders/{id}`, `GET /orders?ids=&status=&sku=&customerId=`, `GET /customers?name=`, `GET /customers/{id}`

`feat/07b-order-create`
- [x] API: `POST /orders`(멱등, 202). 운영자 헤더 없으면(외부 채널) `createdBy` null
- [x] 등록 시 `OrderCreated` outbox (customerGrade 포함)

**DoD**: curl 등록 → 202 + Kafka UI에 OrderCreated (07b)

#### `fe/08-fe-init` · 사람 1
- [x] Vite + Vue 3 + TS + Pinia + Router, 프록시(`/api` → 8080)
- [x] 3단 레이아웃(대화 목록 / 본문 / 알림), 라우트 골격(`/login`, `/`, `/dashboard`, `/policies`, `/simulator`, `/dev/action-card`) — 3단은 `ChatView`(25 대화 목록·채팅 + 18 알림 패널), 공통 레이아웃 컴포넌트 대신 화면마다 공통 헤더 `AppHeader`, `/dev/action-card` 는 23 (개발 서버에서만)
- [x] `api/http.ts`(axios 인스턴스, 에러를 `ApiError` 로 변환, 401 이면 로그인 화면), 화면 컴포넌트 (`api/types.ts`는 03 에서 작성)

**DoD**: 모든 라우트 이동, 레이아웃 표시

#### `feat/09-stock-api` · 사람 2
- [x] Flyway V1(`ddl/stock_svc.sql` + 공통 테이블), V2 품목 시드(수량 0)
- [x] 엔티티: `Product`, `Stock`, `StockReservation`(Persistable), `StockReceipt`
- [x] `StockRepository` 조건부 UPDATE ... RETURNING 4종(JdbcTemplate 조각 `StockQuantityUpdates`) + **DB 테스트(가용 부족 시 0행, CHECK 제약 위반 불가, 동시 예약 2건 → 1건)**
- [x] API: `GET /stocks/{sku}`, `GET /stocks?skus=`, `GET /products?q=`, `POST /stocks/{sku}/receipts`(멱등), `GET /stocks/{sku}/receipts`
- [x] 시드 러너(입고 로직으로 초기 수량, `stock.seed.enabled`, 테스트에서 끔)
- [x] 입고 시 `StockReceived` outbox (`feat/09b-stock-received`, `opstalk.outbox.enabled: true`). 시드 입고 이벤트의 `operatorId`는 null(시스템)

**DoD**: curl 입고 → Kafka UI에 StockReceived ✅ · 같은 키 입고 2회 → 1회 반영 ✅

#### `feat/10-readmodel-projector` · 사람 2
- [x] Flyway(`ddl/readmodel.sql`), projector_user 실행 · agent_user SELECT 확인 (INSERT·`stock_svc` 접근은 거부됨)
- [x] `OrderProjection`, `StockProjection` ([09](09-readmodel.md) 4장), 리스너 `ReadModelEventListener`(두 토픽)
- [x] 테스트(**EventFixtures로 가짜 이벤트 발행**): 주문 이벤트 순서대로 상태 반영 / 재고 snapshot 역순 도착 → 최신 버전 유지 / 중복 이벤트 무시 + 경계 6개(실제 Kafka 소비 포함)

**DoD**: 테스트 3개 통과 ✅

---

### 3주차 — Saga

#### `feat/11-order-saga` · 사람 1
- [x] `stock-events` 리스너 → StockReserved: `confirm()` → OrderConfirmed / StockReserveFailed: `markStockShort()` → OrderStockShort
- [x] CANCELLED·TIMEOUT 상태에서 늦게 온 결과는 무시(processed 기록만)
- [x] 테스트(**EventFixtures로 StockReserved/Failed 발행**): PENDING → CONFIRMED / PENDING → STOCK_SHORT / CANCELLED에 StockReserved → 변화 없음 / 같은 이벤트 두 번 → 이벤트 1개만 발행

#### `feat/12-order-commands` · 사람 1
- [x] `POST /orders/{id}/cancel`, `/retry`, `/ship` (전부 멱등, 비관적 락) → OrderCancelled(previousStatus) / OrderRetryRequested / OrderShipped
- [x] 잠금 대기 3초 초과 → `OrderBusyException` → 409 `ORDER_BUSY` ([06](06-api-spec.md) 1.3)
- [x] 테스트: 허용 상태별 성공, 불허 상태 409 / **같은 주문 출고·취소 동시 요청 → 하나만 성공** / 같은 키 2회 → 1회

#### `feat/13-stock-saga` · 사람 2
- [x] `order-events` 리스너 → `ReservationService`
  - OrderCreated·OrderRetryRequested → 예약 (RESERVED면 재발행, RELEASED면 무시, 없는 sku → UNKNOWN_SKU)
  - OrderCancelled → 해제 / 예약 없으면 방어행
  - OrderShipped → 출고 차감
- [x] 잠금 순서: `stock_reservation` → `stock`
- [x] 테스트(**EventFixtures로 주문 이벤트 발행**): 충분 → StockReserved / 부족 → Failed / **가용 10에 8개 2건 동시 → 1건만 예약** / 취소 → 해제 / 취소 선도착 → 방어행 → 뒤늦은 예약 무시 / 출고 → on_hand·reserved 감소

#### `feat/14-gateway-auth` · 사람 2
- [x] 라우트([06](06-api-spec.md) 1.1), `StripPrefix=1`, SSE 경로 응답 타임아웃 해제 — `gateway/application.yml`, 확인용 `/api/health` 라우트 포함
- [x] `POST /api/auth/login|logout`, `GET /api/auth/me` — 설정 파일 계정, BCrypt, JWT HttpOnly 쿠키
- [x] 글로벌 필터: JWT 검증 → 외부 `X-Operator-Id` 제거 후 JWT 값 설정 → `X-Trace-Id` 생성 (WebFilter라 Gateway 자체 API에도 적용. 접근 로그에 traceId, 에러는 06 1.3 형식)
- [x] 테스트: 쿠키 없음 401 / 위조 `X-Operator-Id` 무시

#### `test/15-saga-integration` · 같이 · **체크포인트 1** (3주차 마지막 날 반나절)
- [x] 진짜 주문·재고 서비스 + 프로젝터를 함께 띄워 [13](13-testing.md) 시나리오 S1~S10 확인 (`e2e-test` 모듈, [13](13-testing.md) 3.1)
- [x] 불변식 검사 SQL 통과 (예약 합계 일치, 미발행 outbox 0)
- [x] 여기서 나온 계약 불일치는 04·06 문서와 코드를 그 자리에서 수정 — 불일치 없음

**DoD**: S1~S10 자동 테스트 통과 · 여기가 늦어지면 4주차 이후 전체가 밀리므로 최우선

---

### 4주차

#### `feat/16-order-timeout` · 사람 1
- [x] 1분 주기 스케줄러: 후보 ID → 건별 트랜잭션 `findByIdForUpdate` → `timeout()` → OrderCancelled(reason=TIMEOUT)
- [x] `order.pending-timeout: PT10M`
- [x] 테스트: 주문 쪽(10분 경과 → TIMEOUT + `OrderCancelled(reason=TIMEOUT)`, 후보 조건, 확정과 경합, 중복 처리, 잠금 실패 건만 건너뜀). 재고 리스너 정지 → 재개 후 예약 남지 않음(S11 전체)은 15 통합 시나리오에서

#### `feat/17-notification-sse` · 사람 1
- [x] Flyway(`ddl/notification_svc.sql` + processed_events)
- [x] 두 토픽 리스너 → 문구·레벨([06](06-api-spec.md) 5장) → 저장
- [x] `GET /notifications/stream`: SseEmitter 레지스트리, `Last-Event-ID` 재전송, 25초 하트비트, 30분 만료 / `GET /notifications?afterId=`
- [x] 테스트: 같은 이벤트 2번 → 알림 1개 / 재연결 시 누락분 수신

#### `fe/18-fe-notifications` · 사람 1
- [x] 알림 패널: 최초 `afterId=0` 로드 + `EventSource` 연결, 레벨별 색, 연결 상태 표시
- [x] `stores/notifications`, `orderId → 최신 알림` 조회 함수 (확인 카드에서 사용)

#### `fe/19-fe-login` · 사람 2
- [x] 로그인 화면, 인증 가드(`/api/auth/me`), 로그아웃, 401 시 로그인 이동 ([10](10-frontend.md) 4.1)

#### `feat/20-agent-chat` · 사람 2
- [x] Spring AI 설정([08](08-agent-ai.md) 4장), Flyway(`ddl/agent_svc.sql`)
- [x] 대화 API(생성·목록·기록), `ChatStreamSink` 구현(SseEmitter), `ChatOrchestrator`
- [x] 시스템 프롬프트, 최근 20개 기록, clientMessageId 중복 방지
- [x] `ToolContext`에 `ToolContextKeys` 값 전달 (사람 1의 제안 도구가 사용)

**DoD**: curl `-N`으로 질문 → 토큰 스트리밍 (도구 없이)

#### `feat/21-agent-read-tools` · 사람 2
- [x] `client/StockClient`, `client/OrderClient`의 **조회 메서드** (쓰기 메서드는 22에서 사람 1이 추가)
- [x] `ReadModelQueries`(SELECT 전용), views API(`/agent/views/*`)
- [x] 조회 도구 8종 + `tool` 진행 이벤트 (새 도구 클래스는 `implements AgentTools`, [08](08-agent-ai.md) 6.1)
- [x] 테스트: 도구 단위(가짜 서비스 `FakeServiceApi`) / 수동: "A-100 몇 개야?"

---

### 5주차

#### `feat/22-agent-actions` · 사람 1 (크면 22a 엔티티·제안 / 22b 확인·실행으로 쪼갬)
- [x] `action/`: `PendingAction`(+Item, `@Version`), `ProposalService`(원본 재검증, [08](08-agent-ai.md) 7.1 표) — 22a. 확인·실행 상태 전이는 22b
- [x] `tools/ProposalTools`: propose_order/receive/retry/ship/cancel → `ChatStreamSink.action()` — 22a
- [x] `OrderClient`·`StockClient`에 쓰기 메서드 추가 (멱등성 키 `actionId:itemNo`) — 22b
- [x] `ActionController`: 조회, confirm(3단계: 선점 → 실행 → 결과), reject, retry-failed / 만료 스케줄러 / EXECUTING 잔류 복구 — 22b
- [x] 테스트(**FakeChatStreamSink + FakeServiceApi**, WireMock 대신 21 에서 만든 가짜 서버): 상태 안 맞는 주문 제외(22a) / 동시 confirm 2회 → 1회 실행 / 일부 실패 → PARTIAL → retry-failed / 만료 → 409 / 남의 카드 → 403 — 22b

#### `fe/23-fe-action-card` · 사람 1
- [x] `components/action/ActionCard.vue`: 체크박스, 경고, 근거, 남은 시간, 확인·거절·재시도, 상태별 표시([10](10-frontend.md) 7장)
- [x] 확인 키 `confirm:{actionId}`, 클릭 즉시 비활성화
- [x] 알림 store와 연결: 항목 옆에 확정/보류 결과
- [x] `/dev/action-card`(개발 서버에서만)에서 상태별 목 카드 확인 → 채팅 `MessageBubble`에 연결

#### `feat/24-agent-rag` · 사람 2
- [x] `PolicyIngestor`(섹션 + 토큰 분할), `search_policy` 도구, 정책 API
- [x] 시드 정책 문서 5개 작성 (**재처리 우선순위·출고·취소 규칙은 사람 1이 리뷰**) + 기동 시 자동 적재
- [x] 테스트: "재처리 순서" 검색 → policy-01 3장 상위 (실제 임베딩 1위, [08](08-agent-ai.md) 9.5)

#### `fe/25-fe-chat` · 사람 2
- [x] 대화 목록, `sse/chatStream`(fetch-event-source), 스트리밍 말풍선, 도구 진행 표시, 기록 복원 ([10](10-frontend.md) 5.1)
- [x] `action` 이벤트 → 사람 1의 `ActionCard` 컴포넌트 렌더 — `MessageBubble` 에 연결

**5주차 마지막 날 반나절 같이**: 실제 대화에서 제안 → 카드 → 확인까지 연결 확인

---

### 6주차

#### `feat/26-agent-followup` · 사람 1
- [x] RECEIVE DONE → readModel 보류 주문 + 정책 검색 → 재처리 카드(주문은 코드가 고름) → LLM 안내 문장 → 확인 응답 `followUp` ([08](08-agent-ai.md) 7.3.1)
- [x] 화면: `followUp`을 채팅에 이어 붙임 (25 에서 만들어 둔 `appendAssistant` 사용, 채팅 store 변경 없음)

#### `fe/27-fe-order-dashboard` · 사람 1
- [x] 주문 현황 표(상태 필터, 거래처 검색), 보류 요약 ([10](10-frontend.md) 5.4)

#### `chore/28-dockerize` · 사람 1
- [x] 멀티 스테이지 `Dockerfile` — 서비스별이 아니라 **루트 공통 1개**(`MODULE` 빌드 인자, [11](11-infra-local.md) 1장), 프론트 빌드 → Nginx
- [x] `docker compose --profile app up -d --build` 한 번으로 전체 기동 (빈 서비스 기준 확인)
- [x] 6주차: 기능이 다 들어간 상태로 다시 기동 확인, 메모리·healthcheck·SSE 프록시 점검, 시연용 시드·환경 변수 정리 ([11](11-infra-local.md) 1장). 시연 시작 상태(A-100 가용 0, 보류 2건)는 32 의 `reset-demo.sh`

#### `fe/29-fe-stock-policies` · 사람 2
- [x] 재고 현황 표, 정책 문서 목록·편집(저장 시 재적재) ([10](10-frontend.md) 5.2)

#### `feat/30-simulator` · 사람 2
- [x] `POST /simulator/bursts`, `GET /simulator/bursts/{id}` + 시뮬레이터 화면 ([06](06-api-spec.md) 7장, [10](10-frontend.md) 5.3)

#### `test/31-e2e` · 같이 · **체크포인트 2**
- [x] 전체 compose 환경에서 [13](13-testing.md) S1~S15 (자동, 13 3.1)
- [x] 에이전트 수동 점검표 10개 ([13](13-testing.md) 6장, 2026-12-16 항목당 1회 통과)
- [x] 장애: 알림 서비스 중지 → 재시작, 재고 서비스 중지 → 복구 (자동, `ServiceOutageE2ETest`). 시연 절차는 32

#### `chore/32-demo-runbook` · 같이
- [x] `scripts/reset-demo.sh`: 초기화 → 시드 → 시연 시작 상태(A-100 가용 0, 보류 2건)
- [x] [`docs/demo-runbook.md`](demo-runbook.md): 시연 대본, 장애 시연 절차, 실패 시 대처

#### `release/1.0.0` · 같이
- [x] 버그 수정만 → main 머지 → 태그 `v1.0.0` → develop 역머지 (2026-12-21, #49)

### 1.0.0 이후

#### `chore/33a-metrics-infra` · 사람 1
- [x] 서비스 7개 `/actuator/prometheus`, compose `monitoring` profile(Prometheus·Grafana), 서비스 개요 대시보드 ([11](11-infra-local.md) 9장, [ADR-0027](adr/0027-metrics-prometheus-grafana.md))

#### `feat/33b-saga-metrics` · 사람 1
- [x] Saga 시간, 미발행 outbox, 확인 카드 실행 시간, Kafka 컨슈머 지연 + Kafka·Saga 대시보드

#### `test/33c-load-k6` · 사람 1
- [x] k6 부하 시나리오(주문 등록 단계별, 같은 품목 동시, 출고·취소 혼합)와 측정 결과 문서 ([performance.md](performance.md), [load-test/](../load-test/README.md))

#### `refactor/listener-concurrency` · 사람 1
- [x] 리스너 동시성 3, outbox 릴레이 묶음 비동기 발행, Saga 히스토그램 5분, 부하 대시보드 리스너 패널. 재측정: 초당 150 → 200건 ([performance.md](performance.md) 6장)
- [ ] 여러 품목 L2, 부하 발생기 분리 (업무 TPS 상한 약 180 의 원인 나누기)

### AI 고도화 · 사람 1

#### `test/rag-eval`
- [x] 평가 세트(RAG 검색 48, 업무 대화 36)와 실행기, 정책 검색 기준선 ([ai-eval.md](ai-eval.md))

#### `feat/rag-hybrid-search`
- [x] 키워드 검색(BM25)을 더한 하이브리드 검색, LLM 재순위 비교와 재측정. 기본값 `HYBRID_RERANK` ([ai-eval.md](ai-eval.md) 4장)

#### `feat/agent-eval`
- [x] 업무 대화 세트 실행기(항목당 3회), 프롬프트 개선과 재측정. 통과율 84.3% → 93.5% ([ai-eval.md](ai-eval.md) 5장)

#### `release/1.1.0` · 사람 1
- [x] 버전만 올림 → main 머지 → 태그 `v1.1.0` → develop 역머지 (2026-12-22). 1.0.0 이후 #51~#59: 지표 수집, k6 부하 테스트, 처리량 개선(초당 60 → 200건), AI 고도화

#### `fe/design-tokens` · 사람 1
- [x] 디자인 토큰(`styles/tokens.css`)으로 색·글자 크기·둥글기 통일, 글자 대비 4.5:1, 키보드 포커스 표시, 움직임 줄이기, 글자 기호 아이콘을 SVG 로

#### `fe/design-layout` · 사람 1
- [x] 2단계: 간격 토큰, 현황 요약 줄, 채팅 빈 화면(예시 카드·확인 카드 안내), 1280·1024·640px 이하 레이아웃

#### `fe/design-a11y` · 사람 1
- [x] 3단계(ui-ux-pro-max 점검 기준): 상태 표시 통일(`StatusNote`), 본문 건너뛰기 링크, 체크박스 18px, 재고 부족 칸 아이콘(색만으로 구분하지 않음), 카드 종류 글자 대비, `100dvh`, 작은 화면 기준 640 → 768px
- [x] 메인 색을 스킬 추천 운영 콘솔 팔레트로 (`#2563eb`, 회색은 slate 계열). 주황 강조색은 경고 색과 겹쳐 토큰만 두고 쓰지 않음. 디자인 시스템 파일(MASTER.md)은 만들지 않고 `tokens.css` 가 원본

#### `fix/noti-out-of-order` · 사람 1
- [x] 알림 SSE 중복 검사를 "마지막 id 이하"에서 "최근 보낸 id 1,000개"로. 리스너 3스레드에서 늦게 커밋된 알림이 버려지던 문제 ([트러블슈팅 12](troubleshooting/12-sse-out-of-order-drop.md))

#### `fe/chat-smooth` · 사람 1
- [x] 채팅 답변 글자를 화면 갱신마다 고르게 붙임(`utils/smoothText`), 답변이 끝날 때 말풍선·카드가 다시 그려지던 깜빡임 제거, 확인 카드 결과 알림이 덜 오면 5·15초 뒤 목록 API 로 보완

## 6. 매일·매주 같이 할 것

| 언제 | 무엇 | 시간 |
|---|---|---|
| 매일 시작 | 어제 머지된 것, 오늘 할 것, 막힌 것 (특히 🔴 작업 진행 상황) / `develop` rebase | 10분 |
| 상대 PR 올라오면 | 당일 리뷰 (특히 공통·계약) | - |
| 매주 금요일 | 이번 주 머지 목록 확인, 다음 주 브랜치 확정, 문서 변경 이력 정리 · **[4.1](#41-상대-작업에-막히는-지점) 표에서 다음 주 상대가 기다리는 내 작업 확인** | 30분 |
| 3주차 말 | 체크포인트 1 (Saga 통합) | 반나절 |
| 5주차 말 | 에이전트 제안 ↔ 확인 연결 | 반나절 |
| 6주차 | 체크포인트 2 (E2E) | 하루 |
