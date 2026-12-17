# 01. 아키텍처

> v0.2.0

![OpsTalk 전체 구조](diagrams/opstalk-architecture.png)

> 처음이라면 [한눈에 보기](guide/big-picture.md)부터. 그림 원본은 [diagrams/src](diagrams/src/)

## 1. 원칙

1. **데이터는 주인 서비스만 바꿉니다.** 다른 서비스 데이터가 필요하면 그 서비스의 API나 이벤트를 거칩니다. DB 계정 권한으로 강제합니다.
2. **서비스끼리는 상태 변경을 Kafka 이벤트로만 알립니다.** 서비스 간 동기 호출은 에이전트가 하는 조회와 확인된 작업 실행뿐입니다.
3. **에이전트(LLM)는 데이터를 직접 바꾸지 않습니다.** 조회 도구와 작업 제안만 하고, 실행은 운영자의 확인 버튼이 서비스 API를 호출해서 합니다.
4. **상태 규칙의 최종 판단은 데이터를 가진 서비스가 합니다.** 에이전트가 본 값이 낡았어도 서비스가 원본으로 다시 검사합니다.
5. **모든 쓰기 API는 멱등합니다.** `Idempotency-Key` 헤더 필수.

## 2. 구성 요소

```mermaid
flowchart LR
  subgraph Client
    FE[운영 화면<br/>Vue 3]
    SIM[외부 채널 시뮬레이터]
  end
  GW[API Gateway<br/>JWT · route · traceId]
  AG[에이전트 서비스<br/>Spring AI]
  LLM[(OpenAI API)]
  EMB[(OpenAI Embedding)]
  subgraph Saga[Kafka 코레오그래피 Saga]
    ORD[주문 서비스]
    STK[재고 서비스]
    NOTI[알림 서비스]
    PROJ[readModel 프로젝터]
    K{{Kafka<br/>order-events · stock-events}}
  end
  DB[(PostgreSQL 16 + pgvector<br/>서비스별 스키마)]

  FE -->|REST, SSE| GW
  SIM -->|POST /orders| GW
  GW --> AG
  GW --> ORD
  GW --> STK
  GW --> NOTI
  AG -->|tool calling| LLM
  AG -->|임베딩| EMB
  AG -->|조회 도구 · 확인된 작업| ORD
  AG -->|조회 도구 · 확인된 작업| STK
  AG -->|SELECT| DB
  ORD <-->|outbox 발행 · 구독| K
  STK <-->|outbox 발행 · 구독| K
  K --> NOTI
  K --> PROJ
  NOTI -.->|SSE| GW
  ORD --- DB
  STK --- DB
  NOTI --- DB
  PROJ --- DB
```

| 서비스 | 모듈명 | 포트 | 책임 | 소유 스키마 |
|---|---|---|---|---|
| API Gateway | `gateway` | 8080 | 라우팅, 로그인·JWT 발급/검증, traceId 발급, `X-Operator-Id` 전달 | 없음 |
| 주문 서비스 | `order-service` | 8081 | 거래처, 주문 등록·확정·보류·취소·출고·재처리·타임아웃 | `order_svc` |
| 재고 서비스 | `stock-service` | 8082 | 품목, 재고, 예약·해제·출고 차감·입고 | `stock_svc` |
| 알림 서비스 | `notification-service` | 8083 | 이벤트 → 알림 문구 저장 → SSE 전송 | `notification_svc` |
| 에이전트 서비스 | `agent-service` | 8084 | 대화, Tool Calling, 확인 작업, RAG, 채팅 스트리밍 | `agent_svc` (+ readmodel 읽기) |
| readModel 프로젝터 | `readmodel-projector` | 8085 | 이벤트 → 조회 테이블 갱신 | `readmodel` |
| 시뮬레이터 | `simulator` | 8086 | 시연용 주문 대량 생성 | 없음 |
| 프론트엔드 | `frontend` | 5173 (dev) / 3000 (Docker, Nginx) | 로그인, 채팅, 확인 카드, 알림, 현황 | - |
| PostgreSQL | - | 5432 | - | - |
| Kafka (KRaft) | - | 9092 | - | - |
| Kafka UI | - | 8090 | 토픽·메시지 확인 (개발용) | - |

## 3. 동기 호출 허용 목록

여기 없는 서비스 간 HTTP 호출은 만들지 않습니다.

| 호출자 | 대상 | 용도 |
|---|---|---|
| Gateway | 모든 서비스 | 외부 요청 라우팅 |
| 에이전트 | 주문 서비스 | 주문·거래처 조회, 확인된 작업(등록·재처리·출고·취소) 실행 |
| 에이전트 | 재고 서비스 | 재고·품목 조회, 확인된 입고 실행 |
| 시뮬레이터 | 재고 서비스 | 품목 목록 조회(주문 생성용) |
| 시뮬레이터 | 주문 서비스 | 주문 등록 |

내부 호출은 Gateway를 거치지 않고 Docker 네트워크 이름(`http://order-service:8081`)으로 직접 호출합니다. 이때 `X-Trace-Id`, `X-Operator-Id`, `Idempotency-Key` 헤더를 그대로 전달합니다.

## 4. 저장소 구조 (Gradle 멀티 모듈 단일 저장소)

```
opstalk/
├── docs/                         # 이 문서들
├── infra/
│   ├── docker-compose.yml
│   ├── postgres/init/            # 스키마·계정 생성 SQL (00-init.sql)
│   └── kafka/create-topics.sh
├── common/                       # 공통 라이브러리 (실행 X)
│   └── src/main/java/.../common/
│       ├── event/                # EventEnvelope, EventType, Snapshot, Topics
│       ├── outbox/               # OutboxAppender, OutboxRelay, OutboxCleanupScheduler (JDBC)
│       ├── inbox/                # ProcessedEvent 엔티티, InboxGuard
│       ├── idempotency/          # IdempotencyRecord, @Idempotent, IdempotencyAspect
│       ├── web/                  # ErrorResponse, ErrorCode, GlobalExceptionHandler, TraceIdFilter, OperatorContext
│       └── kafka/                # 공통 Producer/Consumer 설정, ErrorHandler
├── gateway/
├── order-service/
├── stock-service/
├── notification-service/
├── agent-service/
├── readmodel-projector/
├── simulator/
├── frontend/                     # Vue 3 + Vite + TypeScript (Dockerfile, nginx.conf 포함)
├── Dockerfile                    # 백엔드 공통 이미지 (MODULE 빌드 인자)
├── build.gradle                  # 공통 플러그인·버전
└── settings.gradle               # include 'common', 'gateway', ...
```

### 서비스 내부 패키지 구조 (주문 서비스 예)

```
order-service/src/main/java/com/opstalk/order/
├── OrderServiceApplication.java
├── api/              # Controller, Request/Response DTO
├── application/      # 유스케이스 서비스 (트랜잭션 경계), 이벤트 리스너
├── domain/           # Order, OrderStatus, Customer, 상태 전이 메서드, 도메인 예외
├── infra/            # Repository, 외부 클라이언트, 스케줄러
└── config/
src/main/resources/
├── application.yml
└── db/migration/     # Flyway: V1__init.sql ... (docs/ddl 내용을 옮겨 둠)
```

- **상태 전이 로직은 `domain`의 엔티티 메서드에 둡니다.** (`order.confirm()`, `order.ship()`) 허용되지 않는 전이는 엔티티가 예외를 던집니다.
- **트랜잭션 경계는 `application` 계층**입니다. 컨트롤러와 리스너는 application 서비스만 호출합니다.
- 이벤트 리스너(`@KafkaListener`)도 `application` 계층에 둡니다. 리스너는 봉투를 풀어 application 서비스를 호출하는 일만 합니다.

## 5. 기술 스택

| 영역 | 기술 |
|---|---|
| 언어·런타임 | Java 21 |
| 프레임워크 | Spring Boot 3.3+, Spring Data JPA, Spring Kafka, Spring Cloud Gateway (WebFlux) |
| AI | Spring AI 1.0 (OpenAI 채팅·임베딩, PgVectorStore) |
| DB | PostgreSQL 16 + pgvector, Flyway |
| 메시징 | Apache Kafka 3.8 (KRaft, 단일 브로커) |
| 프론트 | Vue 3, Vite, TypeScript, Pinia, Vue Router, axios, @microsoft/fetch-event-source |
| 테스트 | JUnit 5, AssertJ, Testcontainers (PostgreSQL, Kafka), Awaitility |
| 실행 | Docker Compose |

## 6. 요청 하나가 흐르는 경로 (예: "50개 들어왔어")

1. 화면 → `POST /api/agent/conversations/{id}/messages` (Gateway가 JWT 검증, `X-Trace-Id` 발급)
2. 에이전트 → LLM(OpenAI): 대화 + 도구 목록
3. LLM → `propose_receive("A-100", 50)` 선택
4. 에이전트: 재고 API로 품목 확인 → `pending_action` 저장 → 확인 카드를 SSE로 화면에 전송
5. 운영자 [예] → `POST /api/agent/actions/{id}/confirm`
6. 에이전트 → 재고 서비스 `POST /stocks/A-100/receipts` (`Idempotency-Key` = actionId:1)
7. 재고 서비스: 입고 이력 + on_hand 증가 + outbox(StockReceived) 한 트랜잭션
8. Outbox 릴레이 → Kafka `stock-events`
9. 알림 서비스: 알림 저장 → SSE "A-100 50개 입고" / 프로젝터: stock_snapshot 갱신
10. 에이전트: 입고 성공 응답을 받은 직후 같은 품목의 보류 주문을 조회해 재처리 제안을 이어서 보냄
