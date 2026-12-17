# OpsTalk 한눈에 보기

> 처음 보는 사람이 10분 안에 전체 흐름을 잡도록 쓴 안내서입니다. 자세한 규칙은 각 절의 **더 보기** 링크(명세 문서)에 있고, 여기에는 요약만 둡니다.
>
> 기준: 2026-12-17 develop · 그림 원본은 [diagrams/src](../diagrams/src/)
>
> 더 깊이: 서비스별 흐름과 규칙은 [services/](services/README.md), 패키지·파일별 설명은 [packages/](packages/README.md)

## 1. 무엇을 하는 시스템인가

**서버를 모르는 운영 담당자가 말로 재고·주문을 다루는 시스템**입니다.

- 담당자가 채팅으로 묻거나 시키면, AI 에이전트가 조회해서 답하거나 **작업을 제안**합니다.
- 제안은 **확인 카드**로 나오고, 담당자가 [예]를 눌러야 실행됩니다. AI 는 데이터를 직접 바꾸지 않습니다.
- 실행된 작업은 주문·재고·알림 서비스가 **Kafka 이벤트로 이어지는 Saga** 로 처리하고, 결과는 화면에 실시간 알림으로 돌아옵니다.

대표 장면 하나로 요약하면 이렇습니다.

| # | 담당자 | 시스템 |
|---|---|---|
| 1 | "A-100 재고 몇 개야?" | 가용 0개, 재고가 없어 멈춘(보류) 주문 2건 |
| 2 | "50개 들어왔어" | 입고 확인 카드 → [예] → 실재고 +50 |
| 3 | | 정책(우선 거래처부터)대로 고른 **보류 주문 재처리 카드** + 근거 |
| 4 | [예] | 재고 예약 → 주문 확정 → 화면에 확정 알림 |
| 5 | (알림 서비스를 끔) | 주문은 그대로 처리되고, 다시 켜면 밀린 알림이 도착 |

## 2. 전체 구조

![OpsTalk 전체 구조](../diagrams/opstalk-architecture.png)

| 구성 요소 | 하는 일 | 데이터 | 담당 |
|---|---|---|---|
| 운영 화면 `frontend` :3000 | 채팅, 확인 카드, 알림, 현황, 정책 문서, 시뮬레이터 | - | 둘 다 |
| API Gateway `gateway` :8080 | 로그인(JWT 쿠키), `/api/**` 를 서비스로 라우팅, traceId | - | 사람 2 |
| 주문 서비스 `order-service` :8081 | 주문 등록·확정·보류·재처리·출고·취소, 10분 타임아웃 | `order_svc` | 사람 1 |
| 재고 서비스 `stock-service` :8082 | 품목, 재고, 예약·해제·출고 차감·입고 | `stock_svc` | 사람 2 |
| 알림 서비스 `notification-service` :8083 | 이벤트 → 알림 문구 저장 → SSE | `notification_svc` | 사람 1 |
| 에이전트 `agent-service` :8084 | 대화, 조회 도구, 확인 카드, 실행, 정책 검색(RAG) | `agent_svc` (+ `readmodel` 읽기) | 둘 다 |
| readModel 프로젝터 `readmodel-projector` :8085 | 이벤트 → 조회용 테이블(주문 현황, 재고 스냅샷) | `readmodel` | 사람 2 |
| 시뮬레이터 `simulator` :8086 | 외부 채널 주문을 대량 생성(시연용) | - | 사람 2 |
| Kafka | `order-events`, `stock-events` 두 토픽 | 이벤트 | - |
| PostgreSQL 16 + pgvector | 서버 1대, **서비스마다 스키마·계정 분리** | - | - |

> 사람 1 = 이민준(주문 축), 사람 2 = 신규철(재고 축). 분담 방식은 [ADR-0018](../adr/0018-vertical-split-two-people.md)

**더 보기**: [01 아키텍처](../01-architecture.md) · [11 로컬 인프라](../11-infra-local.md)

## 3. 서비스끼리 주고받는 방법

통신 방법은 네 가지뿐입니다. 이 표에 없는 연결은 만들지 않습니다.

| 방법 | 누가 → 누구 | 무엇을 | 왜 |
|---|---|---|---|
| **REST (Gateway 경유)** | 화면 → Gateway → 각 서비스 | 화면의 모든 요청 | 인증·라우팅을 한곳에서 ([ADR-0016](../adr/0016-gateway-auth-jwt-cookie.md)) |
| **REST (내부 직접)** | 에이전트 → 주문·재고, 시뮬레이터 → 주문·재고 | 현재 값 조회, 확인된 작업 실행, 주문 생성 | 최신 원본 값이 필요할 때만 ([ADR-0002](../adr/0002-events-for-state-rest-for-reads.md)) |
| **Kafka 이벤트** | 주문 ⇄ 재고, → 알림·프로젝터 | 모든 상태 변경 | 한 서비스가 멈춰도 나머지는 계속 ([ADR-0002](../adr/0002-events-for-state-rest-for-reads.md), [0003](../adr/0003-choreography-saga.md)) |
| **SSE** | 알림 → 화면, 에이전트 → 화면 | 처리 결과 알림, 채팅 답변 스트리밍 | 결과가 나중에 정해지므로 ([ADR-0013](../adr/0013-sse-for-async-results.md)) |

이벤트를 누가 받아서 무엇을 하는지는 아래와 같습니다(● 필수, ○ 선택).

| 이벤트 | 재고 | 주문 | 알림 | 프로젝터 |
|---|:-:|:-:|:-:|:-:|
| OrderCreated | ● 예약 | | | ● 주문 행 생성 |
| OrderRetryRequested | ● 예약 | | ○ "재처리 요청" | ● PENDING |
| OrderConfirmed | | | ● "확정" | ● 상태 |
| OrderStockShort | | | ● "재고 부족 보류" | ● 상태 |
| OrderCancelled | ● 해제(보상) | | ● "취소" | ● 상태 |
| OrderShipped | ● 출고 차감 | | ● "출고" | ● 상태 |
| StockReserved | | ● 확정 | | ● 재고 수치 |
| StockReserveFailed | | ● 보류 | | |
| StockReleased · StockShipped | | | | ● 재고 수치 |
| StockReceived | | | ● "입고" | ● 재고 수치 |

**더 보기**: [04 이벤트 계약](../04-event-contract.md) 6장 · [06 API 명세](../06-api-spec.md)

## 4. 대표 장면을 따라가 보기

1장의 2~4번(입고 → 재처리 → 확정 알림)이 실제로 어떻게 흐르는지입니다. 실선 화살표는 HTTP 호출, 점선 빈 화살촉은 Kafka 이벤트입니다.

![입고 → 재처리 → 확정 알림](../diagrams/opstalk-demo-sequence.png)

| 단계 | 일어나는 일 | 코드 시작점 |
|---|---|---|
| 01–02 | 에이전트가 LLM 과 대화하다 `propose_receive` 도구로 **입고 카드**를 만들어 저장(5분 만료). 데이터는 아직 그대로 | `ChatOrchestrator` → `ProposalTools` → `ProposalService` |
| 03–05 | [예]를 누르면 카드를 잠그고(낙관적 락) 재고 서비스 입고 API 호출. 재고 서비스는 입고 행 저장 + 실재고 증가 + outbox(StockReceived)를 **한 트랜잭션**으로 | `ActionController` → `ActionService` → `ActionExecutor` → `StockCommandService.receive` |
| 06 | 입고가 끝나면 같은 품목 보류 주문을 **코드가 정책 순서로 골라** 재처리 카드를 만들고, LLM 은 안내 문장만 씀 | `FollowUpProposer`, `FollowUpWriter` ([ADR-0023](../adr/0023-follow-up-selected-by-code.md)) |
| 07–08 | [예] → 주문마다 재처리 API. 주문은 비관적 락으로 STOCK_SHORT → PENDING, outbox(OrderRetryRequested) | `OrderCommandService` |
| 09–10 | 재고 서비스가 이벤트를 받아 조건부 UPDATE 로 예약(StockReserved). 주문 서비스가 받아 CONFIRMED + OrderConfirmed | `StockSagaListener` → `ReservationService`, `OrderSagaListener` → `OrderSagaService` |
| 11–12 | 알림 서비스가 확정 이벤트를 알림으로 저장하고 열린 SSE 연결로 보냄. 화면 알림 패널에 도착 | `NotificationEventListener` → `NotificationService` → `NotificationStream`, 화면 `sse/notificationStream.ts` |

그림에서 빠진 것: 모든 이벤트는 readModel 프로젝터도 받아 현황 화면의 표를 갱신하고, 출고·취소·타임아웃 흐름도 같은 방식입니다. 각 흐름의 시퀀스는 [05 Saga 흐름](../05-saga-flows.md)에 있습니다.

## 5. 데이터와 상태

- **주문 상태**: PENDING(처리 중) → CONFIRMED(확정) / STOCK_SHORT(보류) → SHIPPED(출고). 출고 전에는 취소(CANCELLED), 10분 넘게 PENDING 이면 TIMEOUT. [03 1장](../03-domain-state.md)
- **재고 수치**: 가용 = 실재고(on_hand) − 예약(reserved). 확정 때 예약이 늘고, 출고 때 실재고와 예약이 함께 줄어듭니다. [00 5장 용어집](../00-overview.md)
- **확인 카드**: PROPOSED → EXECUTING → DONE / PARTIAL / FAILED, 또는 REJECTED·EXPIRED. [03 3장](../03-domain-state.md)
- **테이블**: 서비스마다 자기 스키마만 씁니다. 서비스를 넘는 조회는 readModel 로 ([ADR-0006](../adr/0006-readmodel-projection.md)). [02 ERD](../02-erd.md)

## 6. 이 시스템을 믿을 수 있게 하는 장치

분산 시스템에서 생기는 문제마다 막는 장치가 하나씩 있습니다.

| 생길 수 있는 문제 | 막는 장치 | 결정 |
|---|---|---|
| DB 저장과 이벤트 발행 중 하나만 성공 | Transactional Outbox | [0004](../adr/0004-transactional-outbox.md) |
| 같은 이벤트가 두 번 오거나 늦게 옴 | Inbox(`processed_events`) + 상태 검사 | [0005](../adr/0005-inbox-dedup.md) |
| 버튼 연타, 타임아웃 후 재시도 | 모든 쓰기 API 의 `Idempotency-Key` | [0014](../adr/0014-idempotency-key-everywhere.md) |
| 같은 주문·재고·카드를 동시에 변경 | 비관적 락 / 조건부 UPDATE / 낙관적 락 | [0015](../adr/0015-concurrency-by-target.md) |
| AI 가 잘못 판단 | 제안만 하고 사람이 확인, 서비스가 원본으로 재검사 | [0010](../adr/0010-ai-proposes-human-confirms.md) |
| 재고 서비스가 오래 멈춤 | 주문 10분 타임아웃 → 취소 이벤트로 예약 해제 | [0003](../adr/0003-choreography-saga.md) |
| 서비스 재시작으로 IP 변경 | Gateway 주소 캐시 5초 | [0025](../adr/0025-gateway-dns-cache-5s.md) |

**더 보기**: [07 동시성·멱등성](../07-concurrency-idempotency.md)

## 7. 코드 지도

```
OpsTalk/
├── common/                공유 계약과 장치: event(봉투·페이로드·enum), outbox, inbox, idempotency, web(에러·traceId), kafka
├── gateway/               로그인·JWT, 라우팅, DNS 캐시 설정
├── order-service/         ┐
├── stock-service/         │ 서비스마다 api / application / domain / infra / config
├── notification-service/  │ (의존 방향 api → application → domain, infra → domain)
├── readmodel-projector/   ┘
├── agent-service/         chat(대화 루프) · tools(LLM 도구) · action(카드·실행·후속 제안) · client(주문·재고 호출) · readmodel · rag
├── simulator/             외부 채널 주문 생성
├── frontend/src/          views · components · stores(Pinia) · sse(채팅·알림 스트림) · api(types.ts = 06 명세)
├── e2e-test/              compose 전체를 띄워 S1~S15·장애 시나리오 검사
├── infra/                 docker-compose, Kafka 토픽, .env.example
└── scripts/reset-demo.sh  시연 시작 상태로 초기화
```

서비스별로 더 자세한 안내서(코드 지도, 클래스 단위 흐름 그림, 규칙, 테스트)는 [services/](services/README.md)에 있습니다.
모든 파일이 어느 패키지에서 무슨 역할을 하는지는 [packages/](packages/README.md)에서 찾아봅니다 (모듈 의존 그림, 계층 규칙 그림 포함).

서비스 코드를 읽을 때는 **`api` 의 Controller 나 `application` 의 Listener 에서 시작**해 `application` 서비스(트랜잭션 경계) → `domain`(상태 전이 규칙) 순서로 따라가면 됩니다.

| 서비스 | 먼저 볼 클래스 |
|---|---|
| 주문 | `OrderController`, `OrderCommandService`, `OrderSagaListener`, `domain/Order` |
| 재고 | `StockController`, `StockCommandService`, `StockSagaListener`, `ReservationService` |
| 알림 | `NotificationEventListener`, `NotificationStream` |
| 프로젝터 | `ReadModelEventListener` |
| 에이전트 | `ChatOrchestrator`, `tools/*Tools`, `ActionService`, `ActionExecutor`, `FollowUpProposer` |
| Gateway | `AuthenticationWebFilter`, `application.yml` 의 routes |
| 화면 | `views/ChatView.vue`, `stores/chat.ts`, `stores/actions.ts`, `sse/*` |

**더 보기**: [14 코드 컨벤션](../14-code-convention.md) 1장

## 8. 다음에 읽을 것

| 목적 | 읽는 순서 |
|---|---|
| 서비스 하나를 깊게 | [서비스 안내서](services/README.md) → 해당 서비스 |
| 이 파일은 뭘 하나 | [패키지 안내서](packages/README.md) → 해당 모듈 |
| 왜 이렇게 만들었나 | [결정 기록(ADR)](../adr/README.md) |
| Saga 와 이벤트를 고치려면 | [04](../04-event-contract.md) → [05](../05-saga-flows.md) → [07](../07-concurrency-idempotency.md) |
| AI 기능을 고치려면 | [08](../08-agent-ai.md) → [06](../06-api-spec.md) 6장 |
| 화면을 고치려면 | [10](../10-frontend.md) → [06](../06-api-spec.md) |
| 실행·시연하려면 | [루트 README](../../README.md) → [11](../11-infra-local.md) → [시연 대본](../demo-runbook.md) |
| 테스트하려면 | [13](../13-testing.md) |
