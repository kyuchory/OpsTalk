# OpsTalk

> **서버를 몰라도 말로 하는 재고·주문 운영**

사내 운영 담당자가 자연어로 재고·주문을 조회하고, AI 가 제안한 작업을 **확인 버튼 한 번으로 실행**하는 시스템이다.
주문·재고·알림 서비스는 **Kafka 이벤트 기반 Saga** 로 이어지고, AI 는 데이터를 직접 바꾸지 않는다.

## 기술 스택

| 구분 | 기술 |
|---|---|
| 언어·프레임워크 | Java 21, Spring Boot 3.5, Spring Cloud Gateway 2025.0 (WebFlux) |
| AI | Spring AI 1.0.3, OpenAI (채팅·임베딩), Tool Calling |
| 메시징 | Apache Kafka 3.8 (KRaft), Transactional Outbox · Inbox |
| 데이터 | PostgreSQL 16 + pgvector, Flyway, 서비스별 스키마 5개 |
| 실시간 | SSE (알림, 채팅 스트리밍) |
| 프론트 | Vue 3.5, TypeScript, Vite 7, Pinia |
| 테스트 | JUnit 5, Testcontainers, 전체 compose 대상 E2E (`e2e-test` 모듈) |
| 지표 | Actuator, Micrometer, Prometheus, Grafana (compose `monitoring` profile) |
| 실행·CI | Docker Compose (컨테이너 11개), GitHub Actions (빌드·테스트·포맷, PR 형식 검사) |

## 전체 아키텍처

![OpsTalk 전체 구조](docs/diagrams/opstalk-architecture.png)

자세한 설명은 [한눈에 보기](docs/guide/README.md) 2장에 있다.

서비스 구성: 화면(`frontend`), API Gateway, 주문, 재고, 알림, 에이전트, readModel 프로젝터, 시뮬레이터

## 핵심 흐름: 말로 시키고, 확인하면 실행된다

### 대표 장면

재고가 없어 멈춘 주문을, 입고 뒤 AI 가 제안한 카드로 다시 처리하는 장면이다. ([설명](docs/guide/README.md#4-대표-장면을-따라가-보기))

![입고 → 재처리 → 확정 알림](docs/diagrams/opstalk-demo-sequence.png)

| # | 담당자 | 시스템 |
|---|---|---|
| 1 | "A-100 재고 몇 개야?" | 가용 0개, 재고가 없어 멈춘(보류) 주문 2건 |
| 2 | "50개 들어왔어" | 입고 확인 카드 → [예] → 실재고 +50 |
| 3 | | 정책(우선 거래처부터)대로 고른 **보류 주문 재처리 카드** + 근거 |
| 4 | [예] | 재고 예약 → 주문 확정 → 화면에 확정 알림 |
| 5 | (알림 서비스를 끔) | 주문은 그대로 처리되고, 다시 켜면 밀린 알림이 도착 |

### 흐름별 요약

| 흐름 | 한 줄 요약 | 설명 |
|---|---|---|
| 주문 Saga | 주문이 `OrderCreated` 를 내면 재고가 예약 결과를 이벤트로 돌려주고, 주문이 확정·보류를 정한다 | [주문 서비스](docs/guide/services/order.md) |
| 재고 예약 | 조건부 `UPDATE … RETURNING` 한 문장으로 가용을 검사하고 예약한다 | [재고 서비스](docs/guide/services/stock.md) |
| 채팅·조회 | 에이전트가 조회 도구 8종과 정책 검색(RAG)으로 답하고 SSE 로 흘려보낸다 | [에이전트](docs/guide/services/agent.md) |
| 확인 후 실행 | 제안은 확인 카드로 저장되고, [예]를 누르면 카드를 잠그고 서비스 API 를 부른다 | [에이전트](docs/guide/services/agent.md) |
| 결과 알림 | 알림 서비스가 이벤트를 알림으로 저장하고 열린 SSE 연결로 보낸다 | [알림 서비스](docs/guide/services/notification.md) |
| 현황 조회 | 프로젝터가 이벤트로 조회용 테이블을 갱신하고, 화면과 에이전트가 읽는다 | [readModel](docs/guide/services/readmodel.md) |

### 주문 상태

`PENDING` 에서 재고 예약 결과로 확정(`CONFIRMED`)이나 보류(`STOCK_SHORT`)가 정해진다. 출고 전에는 취소할 수 있고, 10분 넘게 `PENDING` 이면 타임아웃된다. ([설명](docs/03-domain-state.md))

![주문 상태](docs/diagrams/order-state.png)

### 핵심 설계 결정

| 문제 | 해결 | 근거 |
|---|---|---|
| AI 가 잘못 판단해 데이터를 바꿈 | AI 는 제안만 하고, 사람이 확인한 뒤 서비스 API 로 실행한다. 서비스는 원본으로 다시 검사한다 | [ADR 0010](docs/adr/0010-ai-proposes-human-confirms.md) |
| 재처리할 주문을 LLM 이 잘못 고름 | 대상 주문은 코드가 정책 순서로 고르고, LLM 은 안내 문장만 쓴다 | [ADR 0023](docs/adr/0023-follow-up-selected-by-code.md) |
| DB 저장과 이벤트 발행 중 하나만 성공 | Transactional Outbox | [ADR 0004](docs/adr/0004-transactional-outbox.md) |
| 같은 이벤트가 두 번 오거나 늦게 옴 | Inbox(`processed_events`) + 상태 검사 | [ADR 0005](docs/adr/0005-inbox-dedup.md) |
| 버튼 연타, 타임아웃 후 재시도 | 모든 쓰기 API 에 `Idempotency-Key` | [ADR 0014](docs/adr/0014-idempotency-key-everywhere.md) |
| 같은 주문·재고·카드를 동시에 변경 | 주문은 비관적 락, 재고는 조건부 UPDATE, 확인 카드는 낙관적 락 | [ADR 0015](docs/adr/0015-concurrency-by-target.md) |
| 한 서비스가 멈추면 전체가 멈춤 | 상태 변경은 Kafka 이벤트, 최신 원본이 필요할 때만 REST | [ADR 0002](docs/adr/0002-events-for-state-rest-for-reads.md) |
| 재고 서비스가 오래 멈춤 | 주문 10분 타임아웃 → 취소 이벤트로 예약 해제 | [ADR 0003](docs/adr/0003-choreography-saga.md) |

결정 27개 전체는 [결정 기록](docs/adr/README.md)에 있다.

### 검증

단위·통합 테스트(Testcontainers) 외에, 전체 서비스를 compose 로 띄우고 Gateway API 로 시나리오 15개와 장애 2건을 확인했다. 시나리오 표와 방법은 [13 테스트](docs/13-testing.md) 3장에 있다.

- **E2E 17개:** S1~S15 와 장애 복구 2건이 로컬 compose 에서 모두 통과했다 (약 2분 20초, [#40](https://github.com/kyuchory/OpsTalk/pull/40)). CI 는 이 모듈을 실행하지 않는다.
- **재고 동시성:** 가용 10에 8개 주문 2건이 동시에 오면 1건 확정, 1건 보류, 예약 합계 8 (S4). S1~S10 은 4번 연속 실행해 모두 통과했다 ([#29](https://github.com/kyuchory/OpsTalk/pull/29)).
- **중복 실행:** 같은 `Idempotency-Key` 로 출고 2회 → 1회만 차감, 두 응답 동일 (S10). 확인 카드 동시 2회 → 1회 실행, 다른 하나 409 (S14).
- **장애 복구:** 재고 서비스가 멈춰도 주문은 접수되고 복구하면 확정된다. 알림 서비스가 멈춰도 주문은 확정되고, 복구하면 밀린 알림이 한 번씩 온다.
- **부하:** k6 로 주문 등록을 단계별로 올려 병목을 찾고 고쳤다. 처음에는 초당 60건에서 주문 서비스 outbox 릴레이가 밀렸고, 가득 찬 배치를 쉬지 않고 이어 보내게 바꾸자 **초당 150건**까지 Saga 가 따라간다 (등록 p95 14ms, Saga p95 1.4초, 실패 0%). 다음 병목인 이벤트 소비는 리스너 동시성 3 과 릴레이 묶음 발행으로 풀어 중단 기준 안에서 **초당 200건** 단계까지 간다 (Saga p95 7.7초). 같은 품목 동시 200건도 확정 50 · 보류 150 으로 맞고, 초당 42건 혼합 10분 동안 쌓이는 것이 없다 ([성능 측정](docs/performance.md)).
- **AI 대화:** 시연 대화 점검표 10개를 실제 모델(`gpt-4.1-mini`)로 항목당 1회 실행해 모두 기대대로였다 (2026-12-16, [13](docs/13-testing.md) 6장).

## 트러블슈팅

원인을 찾아 고친 문제 12건이다. 사례마다 수정 전후를 같은 방법으로 잰 결과가 있다. ([목록](docs/troubleshooting/README.md))

| 증상 | 원인 → 해결 | 문서 |
|---|---|---|
| 주문 잠금 대기 한도 3초가 걸리지 않음 | Hibernate 6.6 이 양수 잠금 힌트를 무시 → `SET LOCAL lock_timeout` | [01](docs/troubleshooting/01-order-lock-timeout.md) |
| Linux CI 에서만 응답 시각이 DB 값과 다름 | `TIMESTAMPTZ` 는 마이크로초 → `Clock` 을 마이크로초로 자름 | [02](docs/troubleshooting/02-timestamp-precision.md) |
| 도구 앞에서 한 말이 도구 알림보다 늦게 나감 | `ChatClient` 의 스레드 전환 → `ChatModel.stream` 직접 호출 | [03](docs/troubleshooting/03-chat-token-order.md) |
| 정상적인 SSE 시간 초과가 503 ERROR 로 찍힘 | 공통 예외 처리기가 장애로 판단 → 전용 처리기 | [04](docs/troubleshooting/04-sse-timeout-error-log.md) |
| 알림 서비스 종료가 30초 걸림 | graceful shutdown 이 SSE 를 기다림 → 종료 시작 때 SSE 를 닫음 | [05](docs/troubleshooting/05-sse-shutdown-delay.md) |
| IP 로 접속하면 전송·저장이 반응 없음 | `crypto.randomUUID` 는 보안 컨텍스트 전용 → `getRandomValues` 로 대체 | [06](docs/troubleshooting/06-random-uuid-insecure-context.md) |
| `down` 후 `up` 하면 Kafka 데이터가 사라짐 | 데이터가 컨테이너 안 `/tmp` → 볼륨에 보관 | [07](docs/troubleshooting/07-kafka-data-lost.md) |
| gateway 를 다시 만들면 화면 API 가 502 | Nginx 가 처음 IP 를 계속 씀 → 10초마다 다시 찾음 | [08](docs/troubleshooting/08-nginx-stale-gateway-ip.md) |
| 서비스를 다시 켜도 90초 넘게 503 | Docker DNS TTL 600초 → gateway DNS 캐시 5초 | [09](docs/troubleshooting/09-gateway-dns-cache.md) |
| 주문이 초당 60건을 넘으면 확정이 몇 초씩 늦어짐 | outbox 릴레이가 배치마다 0.5초 쉼 → 밀려 있으면 이어 보냄 (초당 60 → 150건) | [10](docs/troubleshooting/10-outbox-relay-throughput.md) |
| 주문 처리량 병목을 단계별로 찾아 품 | 릴레이 쉼 → 리스너 1스레드 → 릴레이 응답 대기 (초당 60 → 200건) | [11](docs/troubleshooting/11-saga-throughput-bottlenecks.md) |
| 재처리 후 "확정됨"이 새로고침해야 보임 | 리스너 3스레드로 알림 순서가 섞임 → 보낸 id 목록으로 중복 검사 | [12](docs/troubleshooting/12-sse-out-of-order-drop.md) |

## 빠른 시작

Docker Desktop(메모리 6GB 이상)만 있으면 된다.

```bash
cp infra/.env.example infra/.env        # AI 기능을 쓸 때만 OPENAI_API_KEY 입력
docker compose -f infra/docker-compose.yml --profile app up -d --build
```

1~2분 뒤 **http://localhost:3000** 에서 로그인한다. 계정, IDE 개발 방식, 포트, 문제 해결은 [로컬 실행](docs/local-setup.md)에 있다.

## 문서

| 문서 | 내용 |
|---|---|
| [한눈에 보기](docs/guide/README.md) | 전체 구조, 서비스 관계, 대표 장면과 코드 시작점 (처음 10분) |
| [서비스 안내서](docs/guide/services/README.md) | 서비스별 코드 지도, 클래스 단위 흐름, 규칙, 테스트 지도 |
| [패키지 안내서](docs/guide/packages/README.md) | 모듈 의존, 패키지 그림, 모든 파일의 한 줄 설명 |
| [결정 기록(ADR)](docs/adr/README.md) | 왜 그렇게 정했는가 (27개) |
| [명세 00~14](docs/README.md#명세-0014) | 도메인 상태, 이벤트 계약, API, 동시성, AI, 프론트, 테스트, 컨벤션 |
| [트러블슈팅](docs/troubleshooting/README.md) | 원인을 찾아 고친 문제 10건 |
| [로컬 실행](docs/local-setup.md) | 실행 방법, 포트, 확인 명령, 문제 해결, 협업 규칙 |
| [시연 대본](docs/demo-runbook.md) | 시연 준비, 대본, 장애 시연, 실패 시 대처 |
| [문서 안내](docs/README.md) | 전체 문서 구조와 변경 이력 |

## 만든 사람

각자 맡은 기능을 백엔드부터 화면까지 만들었다. ([브랜치 계획](docs/12-branch-plan.md))

| | 담당 |
|---|---|
| 이민준 [@leeminjxun](https://github.com/leeminjxun) | 주문 축: 주문·알림 서비스, readModel 프로젝터, Outbox·Inbox·Kafka, 확인 후 실행(제안 도구·확인 카드), 인프라 |
| 신규철 [@kyuchory](https://github.com/kyuchory) | 재고 축: 재고 서비스, 에러 형식·traceId·멱등성, 채팅·조회 도구·RAG, Gateway·인증, 시뮬레이터 |
