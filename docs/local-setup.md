# 로컬 실행

> OpsTalk 을 내 PC 에서 띄우고 개발하는 방법이다. 루트 README 에 있던 실행 방법을 그대로 옮겼다(1.0.0).
>
> 범위: 준비물, 실행, 포트, 확인 명령, 실행 중 문제 해결, 저장소 구조, 협업 규칙 · 컨테이너·환경 변수·토픽의 기준은 [11 로컬 인프라](11-infra-local.md)이다.

## 목차

1. [준비물](#1-준비물)
2. [빠른 시작 (전체 한 번에 실행)](#2-빠른-시작-전체-한-번에-실행)
3. [Docker로 실행하기](#3-docker로-실행하기)
4. [평소 개발 방식 (인프라는 Docker, 서비스는 IDE)](#4-평소-개발-방식-인프라는-docker-서비스는-ide)
5. [주소·포트 한눈에 보기](#5-주소포트-한눈에-보기)
6. [자주 쓰는 확인 명령](#6-자주-쓰는-확인-명령)
7. [문제 해결](#7-문제-해결)
8. [저장소 구조](#8-저장소-구조)
9. [협업 규칙](#9-협업-규칙)

---

## 1. 준비물

| 도구 | 버전 | 용도 |
|---|---|---|
| Docker Desktop | 최신 (Compose v2 포함) | **필수.** DB·Kafka·전체 서비스 실행 |
| JDK | 21 | IDE에서 백엔드 서비스를 직접 실행할 때 |
| Node.js | 22 LTS | 프론트를 `npm run dev`로 개발할 때 |

> Docker Desktop의 메모리는 **6GB 이상**으로 설정하세요. (Settings → Resources)
> 전체 실행 시 컨테이너 11개가 약 3.2GB를 씁니다.

Gradle은 설치하지 않아도 됩니다. 저장소에 들어 있는 `./gradlew`를 씁니다.

---

## 2. 빠른 시작 (전체 한 번에 실행)

```bash
git clone <저장소 주소> opstalk && cd opstalk

# 1) 환경 변수 파일 만들기 (처음 한 번)
cp infra/.env.example infra/.env
#    → AI 기능을 쓸 때만 infra/.env 에 OPENAI_API_KEY 입력 (채팅·임베딩 공용) (비워도 서버는 뜹니다)

# 2) 전체 빌드 + 실행
docker compose -f infra/docker-compose.yml --profile app up -d --build

# 3) 상태 확인: 모든 서비스가 (healthy) 가 될 때까지 1~2분
docker compose -f infra/docker-compose.yml --profile app ps
```

브라우저에서 **http://localhost:3000** 을 열면 로그인 화면이 나옵니다. 로컬·시연용 계정은 `operator1`, `operator2` 이고 비밀번호는 [docs/11](11-infra-local.md) 6장에 있습니다.

---

## 3. Docker로 실행하기

### 3.1 구조: compose 파일 하나, 프로필 두 개

`infra/docker-compose.yml` 하나로 관리합니다. `--profile app`을 붙이는지에 따라 뜨는 컨테이너가 달라집니다.

```
                          ┌─────────────────── --profile app 일 때만 ───────────────────┐
 브라우저 ─► frontend:3000 ─► gateway:8080 ─┬─► order-service:8081  ─┐                   │
            (Nginx)          (/api/**)      ├─► stock-service:8082  ─┤                   │
                                            ├─► notification:8083   ─┼─► postgres:5432   │
                                            ├─► agent-service:8084  ─┤   kafka:9092      │
                                            └─► simulator:8086       │   (항상 실행)      │
                                 readmodel-projector:8085 ───────────┘                   │
                          └─────────────────────────────────────────────────────────────┘
```

| 묶음 | 컨테이너 | 언제 뜨나 |
|---|---|---|
| **인프라** | `postgres`, `kafka`, `kafka-init`(토픽 생성 후 종료), `kafka-ui` | 항상 |
| **애플리케이션** | `gateway`, `order-service`, `stock-service`, `notification-service`, `agent-service`, `readmodel-projector`, `simulator`, `frontend` | `--profile app` 을 붙였을 때 |

**기동 순서는 compose가 알아서 지킵니다.**
`postgres`·`kafka` 정상 → `kafka-init` 토픽 생성 완료 → 각 서비스 기동 → 모든 서비스(readmodel-projector 포함) healthy → `gateway` → `frontend`

### 3.2 명령어 모음

> 모든 명령은 **저장소 루트**에서 실행합니다. 길어서 별칭을 만들어 두면 편합니다.
> ```bash
> alias dc='docker compose -f infra/docker-compose.yml --profile app'
> ```
> 아래 표의 `dc` 는 이 별칭입니다.

| 하고 싶은 것 | 명령 |
|---|---|
| **전체 실행** (코드 변경 반영해 다시 빌드) | `dc up -d --build` |
| 인프라만 실행 (IDE 개발용) | `docker compose -f infra/docker-compose.yml up -d` |
| 상태 보기 | `dc ps` |
| 로그 보기 (전체 / 특정 서비스) | `dc logs -f` / `dc logs -f order-service` |
| **서비스 하나만 다시 빌드·재시작** | `dc up -d --build order-service` |
| 서비스 하나 끄기 / 켜기 (장애 시연) | `dc stop notification-service` / `dc start notification-service` |
| 전체 끄기 (DB·Kafka 데이터는 유지) | `dc down` |
| **전체 끄고 데이터까지 삭제** (DB·Kafka 초기화) | `dc down -v` |
| **시연 시작 상태로 초기화** (주문·재고·알림·대화 삭제, [시연 대본](demo-runbook.md)) | `./scripts/reset-demo.sh` |
| 지표 보기 (Prometheus·Grafana 추가, [11](11-infra-local.md) 9장) | `dc --profile monitoring up -d` |
| 컨테이너 안에서 셸 열기 | `dc exec order-service bash` |

> ⚠️ `down` 할 때도 `--profile app`을 붙여야 앱 컨테이너까지 같이 내려갑니다. (`dc` 별칭을 쓰면 자동)

### 3.3 이미지는 어떻게 만들어지나

- **백엔드**: 루트의 [Dockerfile](../Dockerfile) 하나를 7개 서비스가 같이 씁니다. compose가 `MODULE` 빌드 인자로 어떤 모듈을 빌드할지 넘깁니다.
  - 1단계(JDK 21): `./gradlew :<모듈>:bootJar` → 2단계(JRE 21): `app.jar`만 복사해 실행
  - Gradle 캐시를 BuildKit 캐시로 재사용하므로 두 번째 빌드부터 빠릅니다.
  - 직접 빌드: `docker build --build-arg MODULE=order-service -t opstalk/order-service .`
- **프론트엔드**: [frontend/Dockerfile](../frontend/Dockerfile) — Node로 `npm run build` → Nginx가 정적 파일 서빙 + `/api/**`를 gateway로 프록시 (SSE 버퍼링 끔)

### 3.4 환경 변수 (`infra/.env`)

`infra/.env.example`을 복사해서 씁니다. **`infra/.env`는 git에 올라가지 않습니다. API 키는 절대 커밋하지 마세요.**
파일이 없어도 compose 파일의 기본값으로 실행됩니다.

| 변수 | 설명 |
|---|---|
| `POSTGRES_PASSWORD` | postgres 슈퍼유저 비밀번호 |
| `ORDER_DB_PASSWORD` 외 4개 | 서비스별 DB 계정 비밀번호. **`infra/postgres/init/00-init.sql`과 값이 같아야 합니다** |
| `OPENAI_API_KEY` | 에이전트 채팅 + 정책 문서 임베딩(RAG), 키 하나로 둘 다. 비어 있어도 서버는 뜨지만 채팅은 실패합니다 |
| `OPENAI_CHAT_MODEL` | 채팅 모델 (기본 `gpt-4.1-mini`) |
| `OPENAI_BASE_URL` | (선택) OpenAI 호환 주소. SSAFY GMS 키를 쓰면 `https://gms.ssafy.io/gmsapi/api.openai.com` |
| `JWT_SECRET` | Gateway 로그인 토큰 서명 키 (32바이트 이상) |
| `AUTH_COOKIE_SECURE` | (선택) https 배포면 `true`. 기본 `false` |
| `OPERATOR1_PASSWORD_HASH`, `OPERATOR2_PASSWORD_HASH` | (선택) 운영자 비밀번호 BCrypt 해시. `$` 가 있어 작은따옴표로 감쌈 |

### 3.5 DB는 어떻게 초기화되나

- `postgres` 컨테이너가 **처음 생성될 때 한 번만** `infra/postgres/init/00-init.sql`을 실행합니다.
  - 서비스별 스키마(`order_svc`, `stock_svc`, `notification_svc`, `agent_svc`, `readmodel`)와 계정을 만들고 서로의 스키마를 못 보게 막습니다.
- **테이블은 각 서비스가 기동할 때 Flyway가 만듭니다.** (`<서비스>/src/main/resources/db/migration/V*.sql`)
- init SQL을 바꿨다면 볼륨을 지워야 다시 실행됩니다: `dc down -v && dc up -d --build`

---

## 4. 평소 개발 방식 (인프라는 Docker, 서비스는 IDE)

자기가 맡은 서비스는 IDE에서 실행해 디버깅하고, DB·Kafka는 Docker로 띄웁니다.

```bash
# 1) 인프라만 실행
docker compose -f infra/docker-compose.yml up -d

# 2) 서비스 실행 (IDE에서 *Application 클래스 실행 또는)
./gradlew :order-service:bootRun

# 3) 프론트 (처음 한 번 npm install)
cd frontend && npm install && npm run dev      # http://localhost:5173 (/api 는 8080 으로 프록시)
```

- 각 서비스의 `application.yml` 기본값이 `localhost:5432`, `localhost:9092`를 가리키므로 **IDE 실행 시 추가 설정이 필요 없습니다.**
- 일부 서비스만 Docker로 띄우고 싶으면: `dc up -d order-service stock-service`
- 같은 서비스를 IDE와 Docker로 **동시에 띄우지 마세요.** Kafka 컨슈머 그룹이 같아서 메시지를 나눠 가집니다.
- 개인 설정은 `application-local.yml`에 두고 `SPRING_PROFILES_ACTIVE=local`로 실행합니다. (git 제외)

### 빌드·테스트

```bash
./gradlew build                       # 전체 빌드 + 테스트 + 포맷 검사
./gradlew spotlessApply               # Java 포맷 자동 정리 (포맷 검사 실패 시)
./gradlew :order-service:test         # 모듈 하나만 테스트
./gradlew :order-service:bootJar      # 실행 jar → order-service/build/libs/app.jar
```

---

## 5. 주소·포트 한눈에 보기

| 이름 | 주소 | 비고 |
|---|---|---|
| **운영 화면 (Docker)** | http://localhost:3000 | Nginx |
| 운영 화면 (개발 서버) | http://localhost:5173 | `npm run dev` |
| **API Gateway** | http://localhost:8080/api/** | 외부 요청의 유일한 입구 |
| Gateway 상태 | http://localhost:8080/api/health | |
| Kafka UI | http://localhost:8090 | 토픽·메시지 확인 |
| Grafana | http://localhost:3001 | 지표 대시보드 (`--profile monitoring` 일 때만) |
| Prometheus | http://localhost:9090 | 지표 쿼리 (`--profile monitoring` 일 때만) |
| PostgreSQL | `localhost:5432` / DB `opstalk` | 계정은 3.4 참고 |
| Kafka | `localhost:9092` (IDE) / `kafka:29092` (컨테이너끼리) | |
| 서비스 직접 호출 | 8081 order · 8082 stock · 8083 notification · 8084 agent · 8085 projector · 8086 simulator | **IDE 실행 시에만** 열림. Docker에서는 gateway만 외부 노출 |

Gateway 라우팅 (`/api` 접두어를 떼고 전달):

| 요청 경로 | 서비스 |
|---|---|
| `/api/orders/**`, `/api/customers/**` | order-service |
| `/api/stocks/**`, `/api/products/**` | stock-service |
| `/api/notifications/**` | notification-service |
| `/api/agent/**` | agent-service |
| `/api/simulator/**` | simulator |

---

## 6. 자주 쓰는 확인 명령

```bash
# 토픽 메시지 보기 (http://localhost:8090 에서도 가능)
docker exec -it opstalk-kafka-1 /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 --topic order-events --from-beginning --property print.key=true

# 컨슈머 지연 확인 (알림 서비스가 밀려 있는지)
docker exec -it opstalk-kafka-1 /opt/kafka/bin/kafka-consumer-groups.sh \
  --bootstrap-server localhost:9092 --describe --group notification-service

# DB 접속 (서비스 계정으로)
docker exec -it opstalk-postgres-1 psql -U order_user -d opstalk

# 스키마 권한 분리 확인 → "permission denied for schema stock_svc" 가 나오면 정상
docker exec -it opstalk-postgres-1 psql -U order_user -d opstalk -c "select 1 from stock_svc.flyway_schema_history;"
```

---

## 7. 문제 해결

실행하다 막혔을 때 보는 표이다. 개발 중에 원인을 찾아 코드를 고친 사례는 [트러블슈팅](troubleshooting/README.md)에 따로 있다.

| 증상 | 원인 | 조치 |
|---|---|---|
| `schema "order_svc" does not exist` | DB 볼륨이 이미 있어서 init SQL이 실행 안 됨 | `dc down -v` 후 다시 `up` |
| 서비스가 계속 `(health: starting)` → 재시작 반복 | 기동 실패 | `dc logs <서비스>`로 원인 확인 |
| 컨테이너가 `Exited (137)` | 메모리 부족 | Docker Desktop 메모리를 6GB 이상으로 |
| IDE 실행 서비스가 Kafka에 연결 못 함 | 내부 주소(`kafka:29092`)를 씀 | 로컬은 `localhost:9092` |
| `port is already allocated` | 같은 포트를 IDE나 다른 프로그램이 사용 중 | 해당 프로세스 종료, 또는 `lsof -i :8080` 으로 확인 |
| 코드를 고쳤는데 반영이 안 됨 | 이미지 재빌드 안 함 | `dc up -d --build <서비스>` |
| `password authentication failed` | `.env` 비밀번호와 init SQL 비밀번호가 다름 | 두 값을 맞추고 `dc down -v` |
| 서비스를 다시 켜 healthy 인데도 10초 넘게 503 "서비스에 연결할 수 없습니다" | gateway 가 예전 IP 를 기억함(보통 5초 안에 새로 찾음, [11](11-infra-local.md) 1장) | `dc restart gateway` |
| SSE가 30초마다 끊김 | Gateway 응답 타임아웃 | 라우트 `response-timeout: -1` 확인, 하트비트 확인 |

---

## 8. 저장소 구조

```
.
├── docs/                  # 설계 문서 (먼저 읽기)
├── infra/
│   ├── docker-compose.yml # 인프라 + 전체 서비스
│   ├── .env.example       # 환경 변수 예시 → infra/.env 로 복사
│   ├── postgres/init/     # 스키마·계정 생성 SQL (최초 1회)
│   └── kafka/             # 토픽 생성 스크립트
├── scripts/               # reset-demo.sh: 시연 시작 상태로 초기화
├── Dockerfile             # 백엔드 공통 Dockerfile (MODULE 인자)
├── common/                # 공통 라이브러리: 이벤트, Outbox, Inbox, 멱등성, 에러, traceId
├── gateway/               # :8080 라우팅, 로그인·JWT
├── order-service/         # :8081 거래처·주문
├── stock-service/         # :8082 품목·재고
├── notification-service/  # :8083 알림 저장·SSE
├── agent-service/         # :8084 Spring AI 에이전트, RAG
├── readmodel-projector/   # :8085 조회용 테이블 갱신
├── simulator/             # :8086 시연용 주문 생성
├── frontend/              # Vue 3 + Vite + TypeScript
├── build.gradle           # 공통 빌드 설정·버전 (Java 21, Spring Boot 3.5, Spring Cloud 2025.0, Spring AI 1.0)
└── settings.gradle        # 모듈 목록
```

서비스 내부 패키지 규칙(`api` / `application` / `domain` / `infra` / `config`)은 [docs/01-architecture.md](01-architecture.md) 4장을 따릅니다.

---

## 9. 협업 규칙

자세한 내용은 [docs/12-branch-plan.md](12-branch-plan.md). 각자 맡은 기능을 **백엔드부터 화면까지** 끝까지 만듭니다.

| | 사람 1 (주문 축) · 이민준 [@leeminjxun](https://github.com/leeminjxun) | 사람 2 (재고 축) · 신규철 [@kyuchory](https://github.com/kyuchory) |
|---|---|---|
| 서비스 | order-service, notification-service, readmodel-projector | stock-service |
| 공통 | Outbox, Inbox, Kafka 설정 | 에러 형식, traceId, 멱등성 |
| AI | 확인 후 실행 (제안 도구, 확인 작업) | 채팅 스트리밍, 조회 도구, RAG |
| 기타 | infra, Docker | Gateway·인증, 시뮬레이터 |

- `main`: 시연·제출 버전 · `develop`: 통합 브랜치 (**직접 푸시 금지**, PR + 상대방 리뷰 1명)
- 작업 브랜치: 최신 `develop`에서 `{type}/{NN}-{scope}`로 분기 → `develop`으로 PR → **Squash merge**
  - 예: `feat/07-order-api`, `feat/09-stock-api`, `fe/25-fe-chat` (NN은 12번 문서 순번)
  - 브랜치는 **3일 넘게 들고 있지 않습니다.** 크면 `feat/22a-...`, `feat/22b-...`로 쪼갭니다.
- 매일 시작 전: `git fetch && git rebase origin/develop`
- 상대 PR은 **당일 리뷰** · 공통 모듈 변경은 기능 브랜치에 섞지 않고 작은 PR로 따로
- **PR 제목 = develop에 남는 커밋 메시지** (Squash merge): `type(scope): 요약` — 예: `feat(order): 주문 출고 API 추가`, 계약을 깨면 `feat(order)!: ...`
- PR 본문은 템플릿의 `(필수)` 칸을 모두 채웁니다. 제목·본문 형식은 GitHub Action이 검사합니다. ([docs/14](14-code-convention.md) 12장)
- **코드 컨벤션: [docs/14-code-convention.md](14-code-convention.md)** — 포맷은 빌드가 검사합니다 (Java: `./gradlew spotlessApply`, 프론트: `npm run format`)
  - IntelliJ: `google-java-format` 플러그인 설치 → 스타일 **AOSP**로 켜면 저장 결과가 빌드 검사와 같아집니다.
- 이벤트 계약(docs/04)·API 명세(docs/06)는 **문서 PR 먼저 → 상대 승인 → 코드 변경**
- 리뷰어 자동 지정: [.github/CODEOWNERS](../.github/CODEOWNERS) — 담당 구역 파일을 고치면 해당 담당자가 리뷰어로 자동 지정됩니다
- 상대 작업이 아직 없을 때는 가짜 이벤트(`EventFixtures`)·WireMock·`FakeChatStreamSink`로 개발합니다. ([docs/13-testing.md](13-testing.md) 7장)
