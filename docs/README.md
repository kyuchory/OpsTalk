# OpsTalk — 설계 문서

> **서버를 몰라도 말로 하는 재고·주문 운영** · 주문·재고·알림 MSA + 운영 AI 에이전트

> 문서 버전: **v1.13.0** · 기준일: 2026-12-22
> 이 디렉토리는 저장소 루트의 `docs/`에 두고, 개발하면서 함께 갱신합니다.

## 읽는 순서

문서는 목적에 따라 네 묶음입니다. 처음이라면 **이해 → 결정 → 명세** 순서로 읽고, 맡은 일을 할 때 해당 명세를 펼쳐 둡니다.

```
docs/
├── guide/            이해: 처음 보는 사람용 안내서 (그림 + 요약 + 코드 시작점)
├── adr/              결정: 왜 이렇게 만들었나 (맥락 · 대안 · 대가)
├── 00~15-*.md        명세: 구현의 기준 (번호는 코드 주석이 참조하므로 바꾸지 않음)
├── local-setup       운영: 로컬 실행·개발 방법
├── demo-runbook      운영: 시연 준비와 대처
├── troubleshooting/  운영: 원인을 찾아 고친 문제 사례
├── performance       운영: k6 부하 측정 결과
├── ai-eval           운영: RAG·대화 평가 결과
└── ddl/ diagrams/    자료
```

### 이해 (guide)

| 문서 | 내용 | 주로 보는 때 |
|---|---|---|
| [guide/](guide/README.md) | **한눈에 보기**: 전체 구조 그림, 서비스 관계, 대표 장면 시퀀스와 단계별 코드 시작점, 신뢰성 장치, 코드 지도 | **처음** (10분) |
| [guide/services/](guide/services/README.md) | 서비스별 코드 안내서: 하는 일, 코드 지도, 클래스 단위 흐름 그림, 상태도, 주고받는 API·이벤트, 지켜야 할 규칙, 테스트 지도 | 그 서비스 코드를 처음 열 때 |
| [guide/packages/](guide/packages/README.md) | 패키지 안내서: 모듈 의존·계층 규칙 그림, 모듈마다 패키지 그림과 **모든 파일의 한 줄 설명** (`scripts/check-package-docs.py` 로 빠진 파일 검사) | 파일을 열었는데 무슨 역할인지 모를 때 |

### 결정 (adr)

| 문서 | 내용 | 주로 보는 때 |
|---|---|---|
| [adr/README.md](adr/README.md) | 결정 27개 목록 (구조·도메인·신뢰성·AI·구현·개발 방식·운영) | 왜 이렇게 했는지 궁금할 때, 결정을 바꿀 때 |

### 명세 (00~14)

| # | 문서 | 내용 | 주로 보는 때 |
|---|---|---|---|
| 0 | [00-overview.md](00-overview.md) | 목적, 범위, 확정 결정 사항(요약), 용어집 | 처음 |
| 1 | [01-architecture.md](01-architecture.md) | 전체 구조, 서비스 책임, 통신 원칙, 저장소 구조, 포트 | 새 서비스 만들 때 |
| 2 | [02-erd.md](02-erd.md) | 스키마별 ERD, 테이블 설명, 인덱스 | DB 작업 |
| 3 | [03-domain-state.md](03-domain-state.md) | 주문·예약·확인작업 상태 전이 | 도메인 로직 |
| 4 | [04-event-contract.md](04-event-contract.md) | 이벤트 봉투, 토픽, 이벤트별 페이로드, 발행/구독 | 이벤트 발행·구독 구현 |
| 5 | [05-saga-flows.md](05-saga-flows.md) | 시퀀스 다이어그램: 등록·재처리·출고·취소·입고·타임아웃 | Saga 구현 |
| 6 | [06-api-spec.md](06-api-spec.md) | 전 서비스 REST API 명세, 공통 헤더, 에러 코드 | API 구현·프론트 연동 |
| 7 | [07-concurrency-idempotency.md](07-concurrency-idempotency.md) | 비관적 락, 낙관적 락, 조건부 UPDATE, 멱등성 키, Outbox | 쓰기 로직 전부 |
| 8 | [08-agent-ai.md](08-agent-ai.md) | Tool Calling, 도구 명세, 확인 후 실행, RAG, 채팅 스트리밍 | 에이전트 |
| 9 | [09-readmodel.md](09-readmodel.md) | 프로젝터, 조회 테이블, 재구축 | readModel |
| 10 | [10-frontend.md](10-frontend.md) | Vue 화면 구조, 상태 관리, SSE, 개발 순서 | 프론트 |
| 11 | [11-infra-local.md](11-infra-local.md) | Docker Compose, 환경 변수, Kafka 토픽, 계정 | 환경 구성 |
| 12 | [12-branch-plan.md](12-branch-plan.md) | 2인 분담, 사람별·주차별 브랜치, 완료 기준, CODEOWNERS | 매 작업 시작 |
| 13 | [13-testing.md](13-testing.md) | 테스트 전략, 통합 시나리오, 상대 없이 개발하기(가짜 이벤트·스텁) | PR 전 |
| 14 | [14-code-convention.md](14-code-convention.md) | 패키지 구조, 이름 규칙, 계층별 작성 규칙, 예외·로깅·테스트, 프론트 규칙, 자동 포맷, **커밋·PR 메시지 규칙** | 코드 쓰기 전 한 번, PR 전 |
| 15 | [15-load-test.md](15-load-test.md) | 부하 테스트 시나리오(k6), 병목 가설, 목표치, 측정 SQL, 결과 기록표 | 성능 측정 전 |

### 운영·자료

| 문서 | 내용 | 주로 보는 때 |
|---|---|---|
| [local-setup.md](local-setup.md) | 실행 방법, 포트, 확인 명령, 실행 중 문제 해결, 저장소 구조, 협업 규칙 (루트 README 에서 옮김) | 처음 띄울 때 |
| [troubleshooting/](troubleshooting/README.md) | 원인을 찾아 고친 문제 10건: 증상 → 원인 → 해결 → 수정 전후 확인 | 비슷한 문제를 만났을 때 |
| [performance.md](performance.md) | k6 부하 측정: 환경, 시나리오, 단계별 요청·업무 TPS, 병목(주문 outbox 릴레이)과 개선 후보 | 성능을 말할 때, 릴레이를 고칠 때 |
| [ai-eval.md](ai-eval.md) | RAG·대화 평가: 평가 세트(검색 48, 업무 대화 36), 재는 방법, 정책 검색 기준선, 하이브리드·재순위 비교와 기본값 결정, 업무 대화 평가와 프롬프트 개선 | 검색·프롬프트를 고치기 전후 |
| [demo-runbook.md](demo-runbook.md) | 시연 준비, 대본, 장애 시연, 실패 시 대처 | 시연 전 |
| [ddl/](ddl/) | Flyway 마이그레이션 SQL 원본 | DB 작업 |
| [diagrams/](diagrams/) | 그림 PNG·SVG. 원본은 `diagrams/src/*.html` (diagram-design 으로 그림, 브라우저로 열어 확인) | 발표·문서 |

## 문서 관리 규칙

1. **버전**: `MAJOR.MINOR.PATCH`
   - MAJOR: 서비스 경계·이벤트 계약처럼 이미 구현된 코드를 깨는 변경
   - MINOR: 새 API·이벤트·테이블 추가, 결정 사항 변경
   - PATCH: 오타, 설명 보강
2. 문서를 바꾸는 PR은 이 파일의 **변경 이력**에 한 줄을 추가합니다.
3. 이벤트 계약(04)과 API 명세(06)를 바꾸면 **양쪽 담당자가 리뷰**합니다.
4. 코드와 문서가 다르면 문서를 고치거나 코드를 고칩니다. 둘 중 하나가 틀린 상태로 머지하지 않습니다.
5. 결정이 바뀌면 [00-overview.md](00-overview.md)의 결정 사항 표와 [결정 기록](adr/README.md)을 먼저 고치고, 영향받는 문서를 같은 PR에서 함께 고칩니다. 새 결정은 ADR 을 하나 추가합니다.
6. [guide/](guide/)는 명세를 **요약하고 링크**합니다. 규칙을 복사해 두지 않습니다(두 곳이 어긋나지 않게).

## 변경 이력

| 버전 | 날짜 | 변경 |
|---|---|---|
| v1.13.0 | 2026-12-22 | 채팅 매끄럽게(`fe/chat-smooth`). guide 패키지 frontend `utils/smoothText`, stores 설명, 파일 수 44 → 49. 트러블슈팅 12 남은 것에 화면 보완. 12 `fe/chat-smooth`. |
| v1.12.1 | 2026-12-22 | 알림 순서 섞임 수정(`fix/noti-out-of-order`). 트러블슈팅 12, guide 패키지·서비스 notification 중복 검사 설명, 루트 README 트러블슈팅 표(11·12), 12 `fix/noti-out-of-order`. |
| v1.12.0 | 2026-12-22 | 프론트 디자인 3단계(`fe/design-a11y`). 14 10장에 상태 표시(`StatusNote`) 규칙. guide 패키지 frontend `common/StatusNote`, 건너뛰기 링크, base.css. 12 `fe/design-a11y`. |
| v1.11.0 | 2026-12-22 | 프론트 디자인 2단계(`fe/design-layout`). 14 10장 규칙에 간격 토큰. 10 1장·5.2 현황 요약 줄. guide 패키지 frontend `dashboard/` 8개. 12 `fe/design-layout`. |
| v1.10.0 | 2026-12-22 | 프론트 디자인 기반 1단계(`fe/design-tokens`). 14 10장에 색·글자 크기·둥글기는 `styles/tokens.css` 변수, 아이콘은 `AppIcon` SVG 규칙 추가. guide 패키지 frontend 핵심 규칙 4, 진입점·`common/`. 12 `fe/design-tokens`. |
| v1.9.1 | 2026-12-22 | 1.1.0 릴리스(`release/1.1.0`). 코드 버전을 Gradle `1.1.0`, 프론트 `1.1.0` 으로 맞춤. 12 `release/1.1.0`. 문서 내용 변경 없음. |
| v1.9.0 | 2026-12-22 | 이벤트 처리 성능 개선(`refactor/listener-concurrency`). 리스너 동시성 3(공통 기본값), outbox 릴레이를 묶음 비동기 발행으로(같은 순서·재시도 규칙), Saga 시간 히스토그램 상한 30초 → 5분, 부하 대시보드에 「이벤트 소비 (리스너)」 패널. performance.md 6장: 버티는 처리량 초당 150 → 200건, 200건 단계 Saga p95 11.0 → 7.7초, 업무 TPS 상한 약 180 은 그대로(한 품목·기계 CPU). 07 1·8.2·9장, 15 7장, 트러블슈팅 11, guide common 패키지, 12. |
| v1.8.0 | 2026-12-22 | AI 고도화 3단계(`feat/agent-eval`). 업무 대화 실행기 `ai-eval/chat_eval.py`(`run.sh chat`, 로컬 compose·reset-demo 사용, 도구·카드 기계 채점 + LLM 심판, 연결 끊김은 재시도). 시스템 프롬프트 2·3·5항 수정, 7·9항 추가. 실사용 오답(이름으로 물으면 보류 주문 "없다") 수정: 주문 조회 품목 칸이 이름도 받음, 도구 호출 로그(`LoggingToolCallback`), 평가 문항 G7~G9. `ai-eval.md` 5장: 기존 36문항 84.3% → 93.5%, 39문항 94.0%, 작업 요청·카드 100%. 08 5장, guide agent 패키지. |
| v1.7.0 | 2026-12-22 | AI 고도화 2단계(`feat/rag-hybrid-search`). 정책 검색을 하이브리드(임베딩 + BM25, RRF) + LLM 재순위로 바꿈(`agent.policy.search-mode`, 기본 `HYBRID_RERANK`, 실패 시 하이브리드). `ai-eval.md` 4장: 1위 정답률 57% → 95~98%, 검색 평균 0.45초 → 1.8초. 08 9.3·9.5, guide agent 서비스·패키지, 12. |
| v1.6.0 | 2026-12-22 | AI 평가 1단계(`test/rag-eval`). `ai-eval/` 평가 세트 2개(RAG 검색 48, 업무 대화 36)와 실행기(`:agent-service:aiEval`, 평소 빌드 제외), `ai-eval.md` 추가: 정책 검색 기준선 1위 57% · 4개 안 76% · MRR 0.736, 숫자·조건·구어체가 약함, 기준 0.35 만으로는 무관 질문과 못 가름. 12 AI 고도화 계획. |
| v1.5.0 | 2026-12-21 | outbox 릴레이 개선(`feat/outbox-relay-drain`): 가득 찬 배치는 쉬지 않고 이어 보냄(`OutboxRelay.drain()`, 한 주기 최대 `max-drain` 5초). performance.md 5장(개선 후 L2: 초당 60 → 150건, 다음 병목은 리스너 1스레드), L2 중단 기준에 Saga p95 10초. 07 8.1·8.2, 패키지 안내서 common, 15 7장, 루트 README 검증, 트러블슈팅 10. |
| v1.4.0 | 2026-12-21 | k6 부하 측정(`test/33c-load-k6`). `load-test/` 시나리오 4개(L1 기준선, L2 단계 증가와 중단 기준, L3 같은 품목 동시, L4 혼합), `performance.md` 추가(측정 결과, [15](15-load-test.md) 는 시나리오 명세): 주문 등록 초당 60건까지 Saga 가 따라감, 병목은 주문 서비스 outbox 릴레이. Prometheus remote write 수신, 「OpsTalk 부하 테스트」 대시보드. 11 9장 설정·9.2, 12 33c, 루트 README 검증. |
| v1.3.0 | 2026-12-21 | 15 부하 테스트 시나리오 추가(`test/33c-load-k6` 의 시나리오 부분). 질문 Q1~Q5, 병목 가설 H1~H6, 시나리오 L0~L6(설정 실험 E1~E5), 목표치(제안), 측정 SQL, k6 골격, 결과 기록표. 명세 목록에 15. |
| v1.2.0 | 2026-12-21 | 지표 수집 2단계(`feat/33b-saga-metrics`). 직접 만든 지표 4개: 주문 Saga 시간(`opstalk.order.saga`), 미발행 outbox 수·가장 오래 기다린 시간(common `OutboxMetrics`), 확인 카드 실행 시간(`opstalk.action.execution`). 「OpsTalk Kafka·Saga」 대시보드(Kafka 컨슈머 지연, LLM 시간·토큰 포함). 11 9.1, 12 33b. |
| v1.1.0 | 2026-12-21 | 지표 수집 1단계(`chore/33a-metrics-infra`). 서비스 7개 `/actuator/prometheus`(application 태그, HTTP 히스토그램), compose `monitoring` profile 에 Prometheus·Grafana, 「OpsTalk 서비스 개요」 대시보드. 11 9장, ADR-0027, 12 33a~33c 추가와 `release/1.0.0` 체크, local-setup·루트 README 기술 스택. |
| v1.0.0 | 2026-12-21 | 1.0.0 릴리스(`release/1.0.0`). 코드 버전을 Gradle `1.0.0`, 프론트 `1.0.0` 으로 맞춤. 문서 내용 변경 없음. |
| v0.16.0 | 2026-12-21 | 루트 README 를 소개·기술 스택·아키텍처·핵심 흐름·설계 결정·검증·트러블슈팅·문서 순서로 다시 씀. 실행 방법(옛 1~9장)은 `local-setup.md` 로 옮김(장 번호 유지). `troubleshooting/` 추가: 원인을 찾아 고친 문제 10건(#11·#15·#24·#32·#33·#34·#39·#43)과 목록. demo-runbook·guide 의 루트 README 링크를 local-setup 으로. |
| v0.15.0 | 2026-12-17 | 문서 구조 정리 3단계 ②(`docs/guide-packages-2`). `guide/packages/` 에 common·재고·에이전트·Gateway·시뮬레이터 문서 추가(코드를 읽고 정리함, 담당자 확인 필요). 그림 2장(`stock-packages`·`agent-packages`). 검사 스크립트가 `kafka/Xxx` 처럼 폴더를 붙여 쓴 이름도 인정. 이로써 9개 모듈 307개 파일이 모두 문서에 있음. |
| v0.14.0 | 2026-12-17 | 문서 구조 정리 3단계(`docs/guide-packages`). `guide/big-picture.md` → `guide/README.md` 로 옮기고 링크 15곳 수정(폴더마다 README 가 입구). `guide/packages/` 추가: 입구 문서(모듈 의존·계층 규칙·다른 모양 모듈), 주문·알림·readModel·프론트의 패키지별 파일 설명. 의존 화살표는 실제 `import` 를 세어 그림. 그림 5장(`module-deps`·`layer-rule`·`order-packages`·`notification-packages`·`frontend-packages`). `scripts/check-package-docs.py`(빠진 파일·깨진 링크·묶음 개수 검사, CI 미포함). common·재고·에이전트·Gateway·시뮬레이터는 다음 PR. |
| v0.13.0 | 2026-12-17 | 문서 구조 정리 2단계(`docs/guide-services`). `guide/services/` 에 서비스 안내서 8개(주문·알림·readModel·프론트·재고·에이전트·Gateway·시뮬레이터)와 목차. 서비스마다 코드 지도, 클래스 단위 흐름, 주고받는 API·이벤트, 규칙, 테스트 지도. 재고·에이전트·Gateway·시뮬레이터는 코드를 읽고 정리함(담당자 확인 필요). 그림 9장 추가(`order-state`·`order-sequence`·`notification-sequence`·`readmodel-flow`·`frontend-structure`·`stock-sequence`·`agent-chat-sequence`·`agent-action-sequence`·`gateway-flow`, 원본 `diagrams/src/`). big-picture 7·8장에 링크. |
| v0.12.0 | 2026-12-17 | 문서 구조 정리 1단계(`docs/guide-adr`). 묶음을 이해(`guide/`)·결정(`adr/`)·명세(00~14)·운영으로 나눔, 명세 번호·위치는 그대로. `guide/big-picture.md`(전체 구조·서비스 관계·대표 장면 시퀀스와 코드 시작점·신뢰성 장치·코드 지도), `adr/` 결정 26개(00 D1~D22 와 이후 결정을 맥락·대안·대가로). 그림 2장을 diagram-design 으로 새로 그림(`diagrams/opstalk-*.png·svg`, 원본 `diagrams/src/`), 옛 `architecture.png·svg` 삭제(시뮬레이터가 gateway 를 거치는 것으로 잘못 그려져 있었음). 00·01·05·루트 README 에 링크. |
| v0.11.8 | 2026-12-17 | 12: 구현이 끝났는데 체크가 남아 있던 항목 정리(03 계약, 08 프론트 뼈대, 25 확인 카드 연결). 코드와 대조해 확인. |
| v0.11.7 | 2026-12-16 | gateway 가 서비스 IP 를 기억하는 시간을 5초로 제한(`fix/gateway-dns-cache`). 11 1장: gateway → 서비스 주소 조회. demo-runbook·루트 README: 503 안내를 고친 동작에 맞춤. |
| v0.11.6 | 2026-12-16 | 시연 준비(`chore/32-demo-runbook`). `demo-runbook.md` 추가(준비·대본·장애 시연·실패 시 대처), `scripts/reset-demo.sh` 로 시연 시작 상태(A-100 가용 0, 보류 2건) 만들기. 12: 32 완료. |
| v0.11.5 | 2026-12-16 | OpenAI 접속 주소 설정(`chore/31-openai-base-url`). 08·11: `OPENAI_BASE_URL`(선택, SSAFY GMS 키를 쓸 때. 기본은 OpenAI). 13 6장: 에이전트 수동 점검 10개 통과 기록. 12: 31 완료. |
| v0.11.4 | 2026-12-16 | 체크포인트 2 E2E(`test/31-e2e`). 13 3.1: S11~S15 와 서비스 장애 복구를 `e2e-test` 에 추가, 클래스별 시나리오·재현 방법, `E2E_COMPOSE_PROJECT`. S1~S15·장애 2건 통과, 계약 불일치 없음. 12: 31 중 자동 항목 완료, 에이전트 수동 점검 남음. |
| v0.11.3 | 2026-12-16 | Docker 재점검(`chore/28-dockerize`). 11 1~3장·6장: Kafka 데이터를 `kafkadata` 볼륨에 보관(`down` 해도 이벤트·오프셋 유지), 힙 제한, Nginx 가 gateway 이름을 다시 찾음(gateway 재생성 후 502 방지), gateway 가 readmodel-projector 도 기다림, 프론트 healthcheck, 운영자 비밀번호 해시·쿠키 설정을 `.env` 로 전달. 12: 28 완료. |
| v0.11.2 | 2026-12-15 | 주문 현황 화면(`fe/27-fe-order-dashboard`). 10 5.4 구현 메모: 보류 요약 + 주문 표, 조건은 주소(`?status=&customer=&page=`)에 보관, 10초 갱신, 조회 전용. 12: 27 완료. |
| v0.11.1 | 2026-12-15 | 후속 제안 구현(`feat/26-agent-followup`). 08 7.3.1 구현 메모: 주문은 코드가 고르고(정책 순서, 지금 가용 재고, 부분 처리 없음) LLM 은 안내 문장만(실패·5초 초과 시 기본 문장), 저장은 REQUIRES_NEW, SYSTEM_EVENT + 안내 기록. 10 7.1: followUp emit 연결. 12: 26 완료. 설정 `agent.follow-up.*`. |
| v0.11.0 | 2026-12-15 | 후속 제안 계약(`docs/26-follow-up-contract`). 06 6장: confirm·retry-failed 응답에 선택 필드 `followUp`(입고 후 재처리 카드) 추가. 08 7.3 에 있던 필드를 06 과 `types.ts` 에 반영. 구현은 `feat/26-agent-followup`. |
| v0.10.11 | 2026-12-14 | 확인 카드 화면(`fe/23-fe-action-card`). 10 7.1 구현 메모: 카드 상태는 `stores/actions.ts` 사본, 실패 재시도 키는 시도마다 새로(`retry-failed:{actionId}:{UUID}`), 실행 뒤 알림만 항목 결과로 표시, EXECUTING 카드 다시 받기, `/dev/action-card`. 12: 23 완료. |
| v0.10.10 | 2026-12-09 | 비보안 접속에서도 키 생성(`fix/fe-random-uuid`). 10 구조: `utils/id.ts` 의 `newId()` 로 멱등성 키·clientMessageId 생성(`crypto.randomUUID` 는 https·localhost 에서만 있음). |
| v0.10.9 | 2026-12-09 | 알림 서비스 종료 지연 제거(`fix/noti-sse-shutdown`). 06 5장: 종료 시 열린 SSE 연결을 먼저 닫음(graceful shutdown 30초 대기 방지). |
| v0.10.8 | 2026-12-09 | SSE 시간 초과 오류 로그 제거(`fix/common-sse-timeout-log`). 06 1.3: SSE 스트림이 시간 초과로 닫히는 것은 오류가 아님(에러 본문·ERROR 로그 없음). |
| v0.10.7 | 2026-12-09 | 확인 후 실행(`feat/22b-agent-action-confirm`) 반영. 06 6장: 액션 조회·확인·거절·실패 재시도의 에러·응답 상세(SKIPPED 포함, 항목 실패 코드 분류, 같은 키 replay). 대화 기록의 `action` 은 카드 최신 상태. 07 5장: EXECUTING 잔류 복구를 스케줄러(stuck-after 10분)로, 멱등성 키와 함께 쓸 때 1·3단계 REQUIRES_NEW. 08 7.2.1 구현 메모. ddl: confirmed_by·at 주석. 12: 22 완료. 설정 `agent.action.sweep-interval`(PT1M)·`stuck-after`(PT10M). |
| v0.10.6 | 2026-12-09 | 체크포인트 1(`test/15-saga-integration`) 반영. 13 3.1: E2E 실행 방법(`e2e-test` 모듈, `-Pe2e` 일 때만, 환경 변수, 시나리오별 품목·불변식 검사). S1~S10 통과, 계약 불일치 없음. 15 항목 완료(12). |
| v0.10.5 | 2026-12-09 | 제안 도구(`feat/22a-agent-proposals`) 반영. 22 항목 중 엔티티·제안 도구 완료, 확인·실행은 22b (12). 02·ddl: `pending_action.basis` JSONB 추가(V2), JPA 메모. 08 7.1.1 구현 메모(LLM 반환 값, 카드를 만들지 않는 경우, 거래처 선택, 경고 계산, basis, params). 설정 `agent.action.ttl`(PT5M)·`max-items`(50). |
| v0.10.4 | 2026-12-09 | 알림 화면(`fe/18-fe-notifications`) 반영. 18 항목 완료, 채팅 화면(`ChatView`) 오른쪽 칸에 알림 패널을 붙여 3단 배치 (12). 10 6장 구현 메모: 연결 상태 표시, 브라우저가 재연결을 포기했을 때 목록 API 로 채운 뒤 다시 연결, 최근 200개 유지. |
| v0.10.3 | 2026-12-09 | 시뮬레이터(`feat/30-simulator`) 반영. 06 7장: 검증 범위, 시작 전 조회 실패 502, 없는 품목은 코드를 이름으로(UNKNOWN_SKU 보류), traceId 이어 붙임, 진행 기록 메모리·최근 100건·없으면 404. 10 5.3 시뮬레이터 화면 메모. 30 항목 완료(12). |
| v0.10.2 | 2026-12-09 | 재고 현황·정책 문서 화면(`fe/29-fe-stock-policies`) 반영. 10 5.2 메모(주소 `?tab=`·`?doc=`, 재고 필터·10초 갱신, 정책 저장 멱등성 키·검증·저장 안 한 내용 확인, 상단 바 `AppHeader`). 29 항목 완료(12). |
| v0.10.1 | 2026-12-09 | 채팅 화면(`fe/25-fe-chat`) 반영. 10 1장: `/conversations/:conversationId` 주소 추가, 5.1 채팅 화면 구현 메모(스트림 오류 처리·새 대화는 첫 질문 때 생성·같은 clientMessageId 로 다시 보내기·한글 조합 Enter). 25 첫 항목 완료, 카드 렌더는 23 머지 후(12). |
| v0.10.0 | 2026-12-09 | 알림 서비스(`feat/17-notification-sse`) 반영. 17 항목 완료 (12). 06 5장: 놓친 알림 조회 응답(최신 `limit`개, id 오름차순 배열, 최대 100)과 재연결 재전송 범위 명시, UNKNOWN_SKU 보류 문구. 설정 `notification.stream-timeout`(PT30M)·`heartbeat-interval`(PT25S)·`replay-limit`(100). |
| v0.9.10 | 2026-12-09 | 채팅 이벤트 순서 수정(`fix/agent-tool-event-order`) 반영. 08 8장 코드·8.1 메모: ChatClient 대신 ChatModel 을 직접 불러 도구 앞에서 한 말이 도구 알림보다 먼저 나가게 함. 08 1장·6.1 도구 등록 위치 `ChatConfig` → `ChatOrchestrator`. |
| v0.9.9 | 2026-12-09 | 로그인 화면(`fe/19-fe-login`) 반영. 10 4장: http.ts 401 처리를 등록 방식(`onUnauthorized`)으로, 4.1 인증 메모(가드·redirect 검사·세션 만료·로그아웃). 19 항목 완료(12). |
| v0.9.8 | 2026-12-08 | 주문 타임아웃(`feat/16-order-timeout`) 반영. 16 항목 완료, S11 전체 확인은 15로 (12). 설정 `order.pending-timeout`(PT10M)·`order.timeout.scan-interval`(1m), 테스트 프로필은 `order.timeout.scheduler-enabled: false`. |
| v0.9.7 | 2026-12-07 | 정책 문서 RAG(`feat/24-agent-rag`) 반영. 08 9.3: 유사도 기준 0.55 → 0.35(실제 임베딩 측정), 9.5 구현 메모(분할·재적재·시드·측정표). 08 5장 프롬프트 4항(대응 방법·용어도 검색, 출처 형식)·8항(도구 먼저) 추가, 1항 둘째 줄을 실제 파일과 맞춤. 06 6장 정책 API: `GET /agent/policies/{docId}` 추가, 응답·검증·에러. types.ts `PolicyDocument`. 24 항목 완료(12). |
| v0.9.6 | 2026-12-07 | 에이전트 조회 도구(`feat/21-agent-read-tools`) 반영. 08 4장: 서비스 주소 설정을 코드와 맞춤(`services.*`, 연결 2초·응답 5초), 6.1 구현 메모(도구 등록 `AgentTools`, 없음·실패를 값으로). 08 5장 프롬프트 5항·6장: `get_stock` 이 그 품목을 기다리는 보류 주문 건수·수량도 함께 줌. 06 6장: `/agent/views/*` 응답 예시. 09 5장: 보류 주문 조회 최대 50건·정렬 보조키. types.ts readModel 조회 타입 추가. 21 항목 완료(12). |
| v0.9.5 | 2026-12-07 | 출고·취소·재처리 API(`feat/12-order-commands`) 반영. 06 3장: 세 API 공통 404·401·409 `ORDER_BUSY`, 취소 memo 200자·로그만. 12 항목 완료. |
| v0.9.4 | 2026-12-07 | 에이전트 채팅(`feat/20-agent-chat`) 반영. **LLM 을 Claude → OpenAI 로 변경**(00 D8): 키 하나(`OPENAI_API_KEY`)로 채팅·임베딩, 모델 `OPENAI_CHAT_MODEL`(기본 `gpt-4.1-mini`). 08 4장: temperature 0.2·max-tokens 4096, 8.1 구현 메모. 06 6장: 대화 목록 응답(title, updatedAt), 스트림 전 오류는 JSON·중복 메시지 409. types.ts `Conversation` 필드 추가. 공통 에러 응답은 Accept 와 상관없이 JSON. 01·11·13·README·.env.example·compose 의 Anthropic 설정 정리. 20 항목 완료(12). |
| v0.9.3 | 2026-12-07 | 주문 측 Saga 수신(`feat/11-order-saga`) 반영. 11 항목 완료 (12). |
| v0.9.2 | 2026-12-07 | 06 3장 `POST /orders`: `MANUAL`인데 `X-Operator-Id` 없으면 401 `UNAUTHENTICATED`, `EXTERNAL`은 헤더 없이 받아 등록자 null (02 `created_by` 설명과 맞춤, 입고 API와 같은 방식). 새 에러 코드 없음. |
| v0.9.1 | 2026-12-07 | 주문 등록(`feat/07b-order-create`) 반영. 07b 항목 완료, 운영자 헤더가 없는 외부 채널 주문은 `createdBy` null (12). |
| v0.9.0 | 2026-12-07 | 에러 코드 `ORDER_BUSY`(409) 추가: 다른 작업이 같은 주문을 잡고 있어 잠금 대기 3초를 넘김. 같은 키로 다시 보내면 처리됨 (06 1.3, 07 3장, 12). 기존 코드는 그대로(호환). common `ErrorCode`·`frontend/src/api/types.ts` 함께 수정. |
| v0.8.3 | 2026-12-07 | Gateway 로그인·인증(`feat/14-gateway-auth`) 반영. 06 2장: 로그인 실패·공개 경로·서비스 연결 실패 503 메모. 11 6장: 실제 설정, 시연 비밀번호 `opstalk1234`, 해시 만드는 법. 14 항목 완료(12). |
| v0.8.2 | 2026-12-07 | 재고 측 Saga(`feat/13-stock-saga`) 반영. Saga 잠금 대기 3초 메모(07), 13 항목 완료(12). |
| v0.8.1 | 2026-12-07 | 주문 엔티티·조회 API(`feat/07a-order-query`) 반영. 07 3장: 주문 잠금 대기 3초를 `@QueryHints` 대신 `SET LOCAL lock_timeout`으로 구현(Hibernate 6.6 PostgreSQL 방언이 양수 lock.timeout을 무시해 한도 없이 기다림), 대기 초과 시 동작. 03 1장 엔티티 예시의 `shortReason`·`channel`을 common enum(`StockShortReason`, `OrderChannel`)으로 맞춤. 12: 07을 07a(엔티티·조회)·07b(등록)로 쪼갬. |
| v0.8.0 | 2026-12-07 | readModel 프로젝터(`feat/10-readmodel-projector`) 반영. 구현 구조 메모(09 4장), 10 항목 완료(12). |
| v0.7.2 | 2026-12-07 | 재고 입고 시 `StockReceived` 발행 반영(`feat/09b-stock-received`). 09 항목 완료, 시드 입고 이벤트의 `operatorId`는 null (12). |
| v0.7.1 | 2026-12-04 | Outbox·Inbox·Kafka 공통 설정(`feat/04-common-outbox-inbox`) 반영. outbox·processed_events는 JPA 엔티티 없이 JDBC로 처리(`@EntityScan` 불필요, 02 7장·01 4장). Outbox는 `opstalk.outbox.enabled: true`인 서비스에만 등록, 설정 키 `opstalk.outbox.*`(07 8장). 릴레이 헤더에 `traceId` 추가. Kafka 기본값은 common이 가장 낮은 우선순위로 제공 — 서비스 yml에는 bootstrap·group-id만(07 9장). 계약(04·06) 변경 없음. |
| v0.7.0 | 2026-12-04 | 재고 API(`feat/09-stock-api`) 반영. 06 4장: 입고 이력 응답 형태·`receivedBy` 0 = 시스템, 입고 401(운영자 없음), 다건·검색 규칙. 목록 응답 공통 record `common.web.PageResponse`. 조건부 UPDATE는 JdbcTemplate 조각으로 구현(07). 시드 러너는 프로필 대신 `stock.seed.enabled`(09). `types.ts`에 `StockReceiptHistory`. |
| v0.6.1 | 2026-12-04 | 멱등성(`feat/06-common-idempotency`) 반영. 같은 키 판단에 메서드·경로 포함, 첫 요청 대기 한도 `lock-timeout`(기본 10초 → 409), 서비스별 켜기 설정 `opstalk.idempotency.enabled` (07, 12, 14). Testcontainers 1.21.4로 올림(Docker 29 호환). |
| v0.6.0 | 2026-12-04 | 공통 웹 처리(`feat/05-common-web`) 반영. 06 1.3에 에러 코드 `NOT_FOUND`(404, 없는 API 주소)·`METHOD_NOT_ALLOWED`(405) 추가 — 기존 코드는 그대로(호환). `TraceContext`는 `common.trace` 패키지(HTTP·Kafka 공통), `OperatorContext.require()` 추가 (12, 14). |
| v0.5.0 | 2026-12-04 | 계약 코드(`chore/03-contracts`) 반영. 결정: ① 페이로드 enum은 `common/event/type` ② 리스너는 `ConsumerRecord`로 받음(04 8장 예시 수정) ③ `EnvelopeReader`·`EventJson`을 03에 포함 ④ `types.ts`를 08 → 03으로 이동(12, 10). 04 9장 "코드와 문서 맞추기" 추가: 04·06 예시를 계약 테스트가 직접 읽어 검사. 14번 enum 위치 규칙. |
| v0.4.2 | 2026-12-03 | 12번에 4.1 "상대 작업에 막히는 지점" 추가: 사람 간 의존 8곳을 🔴막힘·🟡우회·🟢여유로 분류, 최대 병목(1주차 04·06 → 2주차) 대응. 주차 표 🔴 표시, 매일·매주 점검 항목 보강. (PR #3, 병합 때 누락된 이력 복구) |
| v0.4.1 | 2026-12-03 | 담당자 확정: 사람 1(주문 축) = 이민준 `@leeminjxun`, 사람 2(재고 축) = 신규철 `@kyuchory`. CODEOWNERS 실제 아이디 반영 (12). |
| v0.4.0 | 2026-12-03 | 14번 코드 컨벤션 추가: 계층별 패키지 의존 규칙, 클래스·메서드·외부 이름 규칙, 컨트롤러·서비스·리스너·엔티티·DTO 작성 규칙, 예외·로깅·설정·Flyway·테스트·주석, 프론트 규칙. 포맷 자동 검사 도입(Java: Spotless + google-java-format AOSP, `./gradlew build`에 포함 / 프론트: Prettier + ESLint). 커밋·PR 규칙(14 12장): PR 제목 = Squash 커밋 메시지, 계약 파괴 `!` 표기, PR 본문 필수 칸 6개, 리뷰 코멘트 머리말. GitHub Actions 추가: PR 제목·본문 검사(`pr-check.yml`), 빌드·린트(`ci.yml`). |
| v0.3.2 | 2026-12-03 | 프로젝트 이름을 **OpsTalk**으로 확정. 저장소·Gradle·Compose·DB 이름 `opstalk`, Java 패키지 `com.opstalk.*`, 컨테이너 이름 `opstalk-*` (01, 11). |
| v0.3.1 | 2026-12-03 | 프로젝트 뼈대 반영. 12번에 뼈대로 끝난 항목 표시(01·02 완료, 08·14·28 일부). 백엔드 Dockerfile을 루트 공통 1개(`MODULE` 인자)로, 프론트를 Nginx 컨테이너(:3000)로 확정하고 healthcheck 기동 순서 추가(11, 01). `FakeChatStreamSink` 위치를 common testFixtures → `agent-service/src/test`로 수정(common이 agent-service 타입을 참조할 수 없음, 12·13). Docker 사용법은 루트 README. |
| v0.3.0 | 2026-12-03 | 2인 세로 분담 확정: 사람 1(주문 축)·사람 2(재고 축)가 각자 Saga 한쪽, 공통 모듈, 이벤트 소비자, AI, 화면, 인프라를 하나씩 담당. 12번을 사람별·주차별 브랜치 32개로 재작성(첫날 계약 PR `chore/03-contracts`, 체크포인트 2회, CODEOWNERS). 13번에 가짜 이벤트·WireMock·FakeChatStreamSink 개발 방법 추가. 08·10번에 패키지·디렉토리 담당과 경계 계약(ChatStreamSink, ToolContextKeys, ActionCard) 추가. |
| v0.2.0 | 2026-12-03 | 전체 문서 세트 작성. ERD, API 명세, 락·멱등성 설계, 브랜치 계획, 프론트·인프라·테스트 문서 추가. 멱등성 처리를 서비스별 `idempotency_record` 테이블로 일원화(`orders.idempotency_key` 컬럼 제거). 운영자 인증을 Gateway 설정 기반 계정 + JWT 쿠키로 확정. 포트·라우팅 확정. |
| v0.1.0 | 2026-12-01 | 설계 확정본 초안 (서비스 경계, 이벤트, 상태 전이, DDL 초안) |
