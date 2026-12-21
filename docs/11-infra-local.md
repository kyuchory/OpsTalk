# 11. 로컬 인프라

> v0.3.2 · 위치: `infra/`
>
> **실제 설정의 기준은 `infra/docker-compose.yml`, 사용법은 루트 `README.md`입니다.** 이 문서는 설계 의도와 주요 설정을 설명합니다.

## 1. 실행 방식

| 방식 | 명령 | 쓰는 때 |
|---|---|---|
| 인프라만 | `docker compose -f infra/docker-compose.yml up -d` | 평소 개발. 서비스는 IDE에서 실행 |
| 전체 | `docker compose -f infra/docker-compose.yml --profile app up -d --build` | 통합 확인, 시연 |
| 초기화 | `docker compose -f infra/docker-compose.yml --profile app down -v` | DB 데이터까지 삭제 후 다시 시작 (`--profile app`이 없으면 앱 컨테이너가 남음) |

### 이미지 구성 (뼈대에서 확정)

| 대상 | 방식 |
|---|---|
| 백엔드 7개 | **루트 `Dockerfile` 하나를 공유**. compose가 `build.args.MODULE`로 모듈 지정 → 1단계 JDK 21에서 `./gradlew :<모듈>:bootJar`, 2단계 JRE 21에서 `app.jar` 실행. Gradle 캐시는 BuildKit 캐시 마운트로 재사용 |
| 프론트 | `frontend/Dockerfile`: Node 22로 빌드 → Nginx 서빙(:3000), `/api/**`는 gateway로 프록시(SSE 위해 버퍼링 끔) |
| 기동 순서 | 앱 서비스마다 actuator healthcheck. postgres·kafka healthy → kafka-init 완료 → 서비스 → 전부 healthy(readmodel-projector 포함: 현황 화면이 읽는 테이블을 만듦) → gateway → frontend(Nginx healthcheck) |
| 데이터 보관 | postgres `pgdata`, kafka `kafkadata` 볼륨. `down` 은 유지, `down -v` 는 둘 다 삭제. 한쪽만 지우면 DB 와 이벤트·오프셋이 어긋나므로 항상 같이 지움 |
| Nginx → gateway | `resolver 127.0.0.11` 로 10초마다 이름을 다시 찾음. gateway 만 다시 만들어 IP 가 바뀌어도 502 가 나지 않음 |
| gateway → 서비스 | 서비스 IP 를 최대 5초만 기억함(`services.dns-cache-ttl`). Docker DNS 의 TTL 은 600초라, 그대로 두면 여러 서비스를 껐다 켜 IP 가 바뀌었을 때 최대 10분 동안 503 |
| 메모리 | 서비스마다 `JAVA_TOOL_OPTIONS=-Xmx320m`, kafka 힙 512m, kafka-ui 256m. 전체 약 3.2GB(2026-12-15 측정), Docker Desktop 6GB 이상 권장 |
| 외부 포트 | gateway 8080, frontend 3000, postgres 5432, kafka 9092, kafka-ui 8090. 서비스 개별 포트는 Docker에서 열지 않음 |

## 2. 환경 변수 (`infra/.env`, git 제외 / `.env.example`만 커밋)

```dotenv
# DB
POSTGRES_PASSWORD=postgres
ORDER_DB_PASSWORD=order_pw
STOCK_DB_PASSWORD=stock_pw
NOTIFICATION_DB_PASSWORD=notification_pw
AGENT_DB_PASSWORD=agent_pw
PROJECTOR_DB_PASSWORD=projector_pw

# AI
OPENAI_API_KEY=          # 채팅·임베딩 공용
OPENAI_CHAT_MODEL=gpt-4.1-mini
# OPENAI_BASE_URL=https://gms.ssafy.io/gmsapi/api.openai.com   # 선택: SSAFY GMS 키를 쓸 때

# 인증
JWT_SECRET=change-me-to-32-bytes-or-longer-secret
# 선택: AUTH_COOKIE_SECURE, OPERATOR1_PASSWORD_HASH, OPERATOR2_PASSWORD_HASH (있을 때만 gateway 에 전달)
```

API 키는 절대 커밋하지 않습니다. `.gitignore`에 `infra/.env`, `**/application-local.yml`을 넣습니다.

## 3. docker-compose.yml

```yaml
name: opstalk

services:
  postgres:
    image: pgvector/pgvector:pg16              # PostgreSQL 16 + pgvector 확장 포함
    environment:
      POSTGRES_DB: opstalk
      POSTGRES_PASSWORD: ${POSTGRES_PASSWORD}
      TZ: UTC
    ports: ["5432:5432"]
    volumes:
      - pgdata:/var/lib/postgresql/data
      - ./postgres/init:/docker-entrypoint-initdb.d:ro   # 00-init.sql: 스키마·계정 (최초 1회만 실행)
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U postgres"]
      interval: 5s
      retries: 10

  kafka:
    image: apache/kafka:3.8.0                  # KRaft 모드 (Zookeeper 없음)
    ports: ["9092:9092"]
    environment:
      KAFKA_NODE_ID: 1
      KAFKA_PROCESS_ROLES: broker,controller
      KAFKA_LISTENERS: INTERNAL://:29092,EXTERNAL://:9092,CONTROLLER://:9093
      KAFKA_ADVERTISED_LISTENERS: INTERNAL://kafka:29092,EXTERNAL://localhost:9092
      KAFKA_LISTENER_SECURITY_PROTOCOL_MAP: INTERNAL:PLAINTEXT,EXTERNAL:PLAINTEXT,CONTROLLER:PLAINTEXT
      KAFKA_INTER_BROKER_LISTENER_NAME: INTERNAL
      KAFKA_CONTROLLER_LISTENER_NAMES: CONTROLLER
      KAFKA_CONTROLLER_QUORUM_VOTERS: 1@kafka:9093
      KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR: 1
      KAFKA_AUTO_CREATE_TOPICS_ENABLE: "false"  # 토픽은 스크립트로만 생성 (오타 토픽 방지)
      KAFKA_LOG_RETENTION_HOURS: 168            # 7일
      KAFKA_LOG_DIRS: /var/lib/kafka/data       # 기본값은 컨테이너 안 /tmp 라 down 하면 사라짐
      KAFKA_HEAP_OPTS: "-Xms256m -Xmx512m"
    volumes:
      - kafkadata:/var/lib/kafka/data
    healthcheck:
      test: ["CMD-SHELL", "/opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list"]
      interval: 10s
      retries: 10

  kafka-init:                                   # 토픽 생성 후 종료
    image: apache/kafka:3.8.0
    depends_on: { kafka: { condition: service_healthy } }
    volumes: ["./kafka/create-topics.sh:/create-topics.sh:ro"]
    entrypoint: ["/bin/bash", "/create-topics.sh"]

  kafka-ui:
    image: kafbat/kafka-ui:latest               # provectuslabs/kafka-ui 의 후속 (유지보수 중)
    ports: ["8090:8080"]
    environment:
      KAFKA_CLUSTERS_0_NAME: local
      KAFKA_CLUSTERS_0_BOOTSTRAPSERVERS: kafka:29092
    depends_on: [kafka]

  # ── 아래는 --profile app 일 때만 (요약, 전체는 infra/docker-compose.yml) ──
  order-service:
    <<: *service                                # profiles: [app], healthcheck(actuator) 공통 앵커
    build: { context: .., args: { MODULE: order-service } }   # 루트 Dockerfile 공유
    environment:
      <<: *java-env                             # SPRING_PROFILES_ACTIVE, JAVA_TOOL_OPTIONS
      SERVER_PORT: 8081
      DB_URL: jdbc:postgresql://postgres:5432/opstalk
      DB_USER: order_user
      DB_PASSWORD: ${ORDER_DB_PASSWORD:-order_pw}
      KAFKA_BOOTSTRAP: kafka:29092
    depends_on:
      postgres: { condition: service_healthy }
      kafka-init: { condition: service_completed_successfully }

  # stock-service, notification-service, readmodel-projector 도 같은 형태
  # agent-service 는 OPENAI_API_KEY, OPENAI_BASE_URL, OPENAI_CHAT_MODEL, 주문·재고 URL 추가
  # simulator 는 DB·Kafka 없이 주문·재고 URL만

  gateway:
    <<: *service
    build: { context: .., args: { MODULE: gateway } }
    ports: ["8080:8080"]
    environment:
      <<: *java-env
      SERVER_PORT: 8080
      JWT_SECRET: ${JWT_SECRET:-change-me-to-32-bytes-or-longer-secret}
      ORDER_SERVICE_URL: http://order-service:8081   # 나머지 서비스 URL도 같은 방식
    depends_on:                                 # 모든 서비스가 healthy 된 뒤 기동
      order-service: { condition: service_healthy }
      # ... stock, notification, agent, simulator, readmodel-projector

  frontend:
    profiles: ["app"]
    build: { context: ../frontend }             # Node 빌드 → Nginx
    ports: ["3000:80"]
    depends_on:
      gateway: { condition: service_healthy }

volumes:
  pgdata:
  kafkadata:
```

## 4. Kafka 토픽 생성 (`infra/kafka/create-topics.sh`)

```bash
#!/bin/bash
set -e
BS=kafka:29092
for t in order-events stock-events; do
  /opt/kafka/bin/kafka-topics.sh --bootstrap-server $BS --create --if-not-exists \
    --topic "$t" --partitions 3 --replication-factor 1 \
    --config retention.ms=604800000          # 7일
done
/opt/kafka/bin/kafka-topics.sh --bootstrap-server $BS --list
```

## 5. 서비스 공통 application.yml

```yaml
spring:
  datasource:
    url: ${DB_URL:jdbc:postgresql://localhost:5432/opstalk}
    username: ${DB_USER}
    password: ${DB_PASSWORD}
  jpa:
    open-in-view: false                       # 컨트롤러까지 영속성 컨텍스트 유지하지 않음
    hibernate.ddl-auto: validate              # 스키마는 Flyway만 변경
    properties:
      hibernate.jdbc.time_zone: UTC
  flyway:
    enabled: true
    schemas: ${DB_SCHEMA}                     # order_svc 등
    default-schema: ${DB_SCHEMA}
  kafka:
    bootstrap-servers: ${KAFKA_BOOTSTRAP:localhost:9092}

logging:
  pattern:
    level: "%5p [traceId=%X{traceId:-}]"      # 모든 로그에 traceId
```

## 6. 운영자 계정 (Gateway 설정)

```yaml
# gateway/src/main/resources/application.yml
auth:
  jwt:
    secret: ${JWT_SECRET:...}                 # 32바이트 이상 (짧으면 Gateway 가 뜨지 않음)
    ttl: PT8H                                 # 토큰·쿠키 유효 기간
  cookie-secure: ${AUTH_COOKIE_SECURE:false}  # https 배포면 true
  operators:                                  # 범위상 설정 파일 기반 (회원 관리 없음)
    - id: 1
      username: operator1
      name: 김운영
      password-hash: ${OPERATOR1_PASSWORD_HASH:{bcrypt}$2a$10$...}   # BCrypt 해시만 저장
    - id: 2
      username: operator2
      name: 이물류
      password-hash: ${OPERATOR2_PASSWORD_HASH:{bcrypt}$2a$10$...}
```

- 로컬·시연 기본 비밀번호는 두 계정 모두 `opstalk1234` 입니다. 시연 외 환경에서는 환경변수(`infra/.env`)로 해시를 바꿉니다. 해시에 `$` 가 있으므로 작은따옴표로 감쌉니다.
- 해시 만들기: `htpasswd -bnBC 10 "" 새비밀번호 | tr -d ':\n' | sed 's/^\$2y/$2a/'` → 앞에 `{bcrypt}` 를 붙여 넣습니다.
- 로그인 확인: `curl -c cj.txt -H 'Content-Type: application/json' -d '{"username":"operator1","password":"opstalk1234"}' localhost:8080/api/auth/login` → 이후 `curl -b cj.txt localhost:8080/api/stocks/A-100`

## 7. 자주 쓰는 확인 명령

```bash
# 토픽 메시지 보기 (Kafka UI http://localhost:8090 에서도 가능)
docker exec -it opstalk-kafka-1 /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 --topic order-events --from-beginning --property print.key=true

# 컨슈머 그룹 지연 확인 (알림 서비스가 밀려 있는지)
docker exec -it opstalk-kafka-1 /opt/kafka/bin/kafka-consumer-groups.sh \
  --bootstrap-server localhost:9092 --describe --group notification-service

# 서비스 계정으로 접속해 권한 분리 확인
docker exec -it opstalk-postgres-1 psql -U order_user -d opstalk -c "select * from stock_svc.stock;"
# → ERROR: permission denied for schema stock_svc  (정상)

# 미발행 outbox 확인
docker exec -it opstalk-postgres-1 psql -U order_user -d opstalk \
  -c "select id, event_type, attempt_count, last_error from outbox where published_at is null;"
```

## 8. 문제 해결

| 증상 | 원인 | 조치 |
|---|---|---|
| 서비스 기동 시 `schema "order_svc" does not exist` | init 스크립트가 실행 안 됨 (볼륨이 이미 있음) | `down -v` 후 다시 `up` |
| IDE 실행 서비스가 Kafka에 연결 못 함 | 내부 주소(kafka:29092)를 씀 | 로컬은 `localhost:9092` |
| SSE가 30초마다 끊김 | Gateway 응답 타임아웃 | Gateway 라우트에 `response-timeout` 연장, 하트비트 확인 |
| 이벤트가 안 감 | outbox에 쌓여 있음 | 위 미발행 outbox 쿼리로 `last_error` 확인 |
| `permission denied for table` (에이전트 → readmodel) | DEFAULT PRIVILEGES 이전에 만든 테이블 | `GRANT SELECT ON ALL TABLES IN SCHEMA readmodel TO agent_user;` |

## 9. 지표 (Prometheus · Grafana)

서비스 7개의 지표를 Prometheus 가 모으고 Grafana 가 보여 준다. 둘 다 `monitoring` profile 에만 있다 ([ADR-0027](adr/0027-metrics-prometheus-grafana.md)).

```bash
# 앱과 함께 띄우기 (앱이 이미 떠 있으면 지표 컨테이너 2개만 추가됨)
docker compose -f infra/docker-compose.yml --profile app --profile monitoring up -d
# 지표만 끄기
docker compose -f infra/docker-compose.yml --profile monitoring stop prometheus grafana
```

| 이름 | 주소 | 비고 |
|---|---|---|
| Grafana | http://localhost:3001 | 로그인 없이 보기 가능. 편집은 `admin` / `GRAFANA_ADMIN_PASSWORD`(기본 `admin`) |
| Prometheus | http://localhost:9090 | 쿼리·수집 대상 확인 (Status → Targets) |
| 서비스 지표 원본 | `http://<서비스>:<포트>/actuator/prometheus` | compose 네트워크 안에서만. Gateway 만 `localhost:8080/actuator/prometheus` 로 보임 |

| 설정 | 위치 | 값 |
|---|---|---|
| 수집 대상·주기 | `infra/prometheus/prometheus.yml` | 서비스 7개, 15초 |
| 보관 기간 | compose `prometheus.command` | 7일 (`promdata` 볼륨, `down -v` 로 삭제) |
| 데이터 소스·대시보드 | `infra/grafana/provisioning/`, `infra/grafana/dashboards/*.json` | 화면에서 고친 대시보드는 저장되지 않음. JSON 을 고친다 |
| 서비스 쪽 | 각 `application.yml` `management` | `prometheus` 노출, `application` 태그, `http.server.requests` 히스토그램 |
| 메모리 | compose `mem_limit` | 각 256MB |
| 부하 테스트 결과 수신 | compose `prometheus.command` | `--web.enable-remote-write-receiver`. k6 가 결과를 보냄 ([load-test/](../load-test/README.md)) |

대시보드 「OpsTalk 서비스 개요」 패널은 11개이다.

| 묶음 | 패널 | 지표 |
|---|---|---|
| HTTP (서비스별) | 초당 요청 수, p95 응답 시간, 5xx 비율, API 별 p95 상위 10 | `http_server_requests_seconds` |
| Gateway (경로별) | 초당 요청 수, p95(order·stock·simulator 경로만), 5xx | `spring_cloud_gateway_requests_seconds` (`routeId`) |
| JVM·DB | 힙 사용량, CPU, GC 멈춤, DB 커넥션(사용 중 / 대기) | `jvm_*`, `process_cpu_usage`, `hikaricp_*` |

빼는 것이 세 가지 있다.

| 뺀 것 | 이유 |
|---|---|
| actuator 요청 | Prometheus 수집 자체이다 |
| SSE: `/notifications/stream`, 채팅 전송 `POST /agent/conversations/{id}/messages` | 연결이 끝날 때 한 번 기록돼 몇 분 단위 값이 된다. 같은 경로의 대화 기록 조회(GET)도 함께 빠진다 |
| gateway 의 `uri="UNKNOWN"` | gateway 가 서비스로 넘긴 요청은 `http.server.requests` 에서 경로를 모른다. 같은 요청이 서비스 패널과 Gateway 묶음에 잡힌다 |

Gateway 의 notification·agent 경로는 SSE 가 섞여 있어 p95 패널에서 뺀다. 요청 수와 5xx 에는 들어간다.

### 9.1 직접 만든 지표 (33b)

기본 지표로는 Saga 처럼 202 로 바로 끝나는 흐름의 시간이 보이지 않는다. 그래서 세 가지를 직접 낸다.

| 지표 (Prometheus 이름) | 종류 | 서비스 | 무엇 | 태그 |
|---|---|---|---|---|
| `opstalk_order_saga_seconds` | Timer (히스토그램) | 주문 | `pendingSince`(등록·재처리)부터 확정·보류까지. 커밋된 뒤에만 기록 | `result` = `confirmed` / `stock_short` |
| `opstalk_outbox_unpublished` | Gauge | 주문·재고 | 아직 발행 안 된 outbox 행 수. 수집할 때 조회 | - |
| `opstalk_outbox_oldest_age_seconds` | Gauge | 주문·재고 | 가장 오래된 미발행 행이 기다린 시간. 없으면 0 | - |
| `opstalk_action_execution_seconds` | Timer (히스토그램) | 에이전트 | 확인 카드 실행: 서비스 호출부터 결과 저장까지 | `type` = 작업 종류, `status` = 결과 상태 |

코드는 `OrderSagaMetrics`, common `OutboxMetrics`(Micrometer 가 있을 때만 켜짐), `ActionService.executeAndRecord` 이다.

이미 자동으로 나오는 지표 두 가지도 대시보드에 쓴다.

| 지표 | 누가 냄 | 무엇 |
|---|---|---|
| `kafka_consumer_fetch_manager_records_lag`, `…_records_consumed_rate` | Spring Kafka (Micrometer 연동) | 컨슈머가 밀린 메시지 수, 소비 속도 (서비스·토픽·파티션별) |
| `gen_ai_client_operation_seconds`, `gen_ai_client_token_usage_total` | Spring AI | LLM 호출 시간, 토큰 수 |

대시보드 「OpsTalk Kafka·Saga」 패널은 10개이다.

| 묶음 | 패널 |
|---|---|
| 주문 Saga | Saga 시간 p95·p50(결과별), Saga 처리 수 |
| Outbox · Kafka | 미발행 outbox, 가장 오래 기다린 미발행 outbox, 컨슈머 지연, 소비 속도 |
| 확인 카드 · AI | 확인 카드 실행 시간 p95, 실행 수(결과별), LLM 호출 평균 시간, LLM 토큰 |

### 9.2 부하 테스트 대시보드 (33c)

대시보드 「OpsTalk 부하 테스트」 패널은 8개이다. k6 부하 측정([performance.md](performance.md)) 중에 본다.

| 묶음 | 패널 |
|---|---|
| 들어온 만큼 처리하나 | 주문 등록 vs Saga 처리 (초당), 미발행 outbox · 가장 오래 기다린 시간 |
| 응답 시간 | 주문 등록 p95 (gateway), Saga 시간 p95, k6 가 본 응답 시간 p95 |
| 부하 생성 · 자원 | k6 보낸 요청 · VU, 보내지 못한 요청, 주문 서비스 DB 커넥션 · CPU |

> IDE 로 띄운 서비스는 수집하지 않는다. Prometheus 는 compose 서비스 이름으로만 수집한다.

