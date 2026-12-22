# common 패키지

> 모든 서비스가 함께 쓰는 계약(이벤트 모양, 에러 형식)과 신뢰성 장치(outbox, inbox, 멱등 키)의 패키지 7개, 파일 56개를 정리한 문서이다. 이 모듈을 바꾸면 모든 서비스에 영향이 있어 **계약 PR** 로 다룬다 ([14 1.1](../../14-code-convention.md)).
>
> 경로 기준: `common/src/main/java/com/opstalk/common/` · 파일 56개 · 담당 공동

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 서비스는 common 을 어떻게 붙이는가? | 의존만 추가하면 자동 설정 6개가 빈을 붙이고, outbox·멱등성은 설정으로 켠다 | 0장 전체 그림 |
| 이벤트는 어떻게 발행하는가? | `OutboxAppender.append(...)` 로만 한다. `KafkaTemplate` 을 직접 쓰지 않는다 | 2장 |
| 같은 이벤트·같은 요청이 두 번 오면 어떻게 되는가? | 이벤트는 `InboxGuard`, 쓰기 API 는 `IdempotencyExecutor` 가 한 번만 처리한다 | 3장, 4장 |
| 에러 응답은 어디서 만드는가? | `GlobalExceptionHandler` 와 `ErrorResponseController` 가 모든 오류를 `ErrorResponse` 로 바꾼다 | 5장 |

### 핵심 규칙

**1. 이벤트 발행은 `OutboxAppender` 로만 한다.**

업무 변경과 같은 트랜잭션에서 `outbox` 테이블에 기록하고, 커밋된 기록만 `OutboxRelay` 가 따로 보낸다. `KafkaTemplate` 으로 바로 보내면 롤백된 변경의 이벤트가 나가거나, 커밋된 변경의 이벤트가 사라질 수 있다.

**2. 수신 중복 검사는 `application` 메서드의 첫 줄에서 같은 트랜잭션으로 한다.**

`InboxGuard.tryMarkProcessed` 가 `false` 를 돌려주면 이미 처리한 이벤트이다. 다른 트랜잭션에서 검사하면 업무가 롤백돼도 "처리함" 기록이 남아 이벤트를 잃는다. <!-- 확인 필요: 추론으로 추가 -->

**3. 계약을 바꾸면 원본 문서부터 고친다.**

이벤트는 [04 이벤트 계약](../../04-event-contract.md)과 `EventContractTest`, 에러 코드는 [06 1.3](../../06-api-spec.md)이 원본이다. 이 모듈은 그 코드 표현이다.

### 전체 그림

패키지 구성은 [모듈 의존 그림](README.md#1-모듈-의존)에 있다. 여기서는 어느 서비스가 무엇을 쓰는지를 본다.

| 패키지 | 하는 일 | 주문 | 재고 | 알림 | readModel | 에이전트 | Gateway | 시뮬레이터 |
|---|---|:-:|:-:|:-:|:-:|:-:|:-:|:-:|
| `event` | 봉투·페이로드·enum·토픽 이름 | ● | ● | ● | ● | ● | | |
| `outbox` | 이벤트를 업무 변경과 같은 트랜잭션에 기록하고 발행 | ● | ● | | | | | |
| `inbox` | 같은 이벤트를 두 번 처리하지 않기 | ● | ● | ● | ● | | | |
| `idempotency` | 쓰기 API 멱등 키 | ● | ● | | | ● | | |
| `web` | 에러 응답 형식, 운영자 ID, 목록 응답, traceId 필터 | ● | ● | (자동) | (자동) | ● | ● | ● |
| `kafka` | 리스너 재시도, Kafka 기본값 | (자동) | (자동) | (자동) | (자동) | (자동) | | |
| `trace` | 현재 요청·이벤트의 traceId | ● | ● | ● | ● | ● | ● | ● |

● 는 코드에서 `import` 한다는 뜻이고, (자동) 은 자동 설정으로만 붙는다는 뜻이다.

**서비스는 `common` 을 의존하기만 하면 된다.** `META-INF/spring/…AutoConfiguration.imports` 에 등록된 자동 설정 6개가 빈을 붙인다. outbox 와 멱등성만 설정으로 켠다.

| 설정 | 켠 서비스 | 필요한 테이블 |
|---|---|---|
| `opstalk.outbox.enabled: true` | 주문, 재고 | `outbox` |
| `opstalk.idempotency.enabled: true` | 주문, 재고, 에이전트 | `idempotency_record` |
| (항상) inbox | DB 를 쓰는 서비스 | `processed_events` (리스너가 부를 때만 쓴다) |

> 패키지끼리의 `import` 는 세 갈래이다. `outbox`·`inbox`·`kafka` → `event`, `outbox`·`kafka`·`web` → `trace`, `idempotency` → `web` 이다.

## 1. `event/` — 이벤트 계약

파일 26개이다. 봉투와 도구 10개, 페이로드 11개, enum 5개로 나뉜다. 이벤트 모양의 원본은 [04 이벤트 계약](../../04-event-contract.md)이고, 바꾸면 04 문서와 `EventContractTest` 를 함께 고친다.

### 1.1 봉투와 도구

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`EventEnvelope`](../../../common/src/main/java/com/opstalk/common/event/EventEnvelope.java) | record | 모든 이벤트를 감싸는 봉투. 필드는 아래 표이다. `payloadAs(타입)` 으로 페이로드를 꺼낸다 |
| [`EnvelopeReader`](../../../common/src/main/java/com/opstalk/common/event/EnvelopeReader.java) | class | Kafka 메시지(JSON 문자열)와 `EventEnvelope` 를 서로 바꾼다. 리스너는 `read(record)` 로 봉투를 풀고 `eventType` 으로 분기한다 |
| [`EventJson`](../../../common/src/main/java/com/opstalk/common/event/EventJson.java) | class | 이벤트 JSON 규칙(시간은 ISO-8601 문자열, 모르는 필드는 무시)을 따르는 `ObjectMapper`. Spring 밖(단위 테스트, testFixtures)에서 쓴다 |
| [`EventTypes`](../../../common/src/main/java/com/opstalk/common/event/EventTypes.java) | class | 이벤트 이름 상수 11개 (`OrderCreated` 등). 리스너 `switch` 의 `case` 에 쓴다 |
| [`Topics`](../../../common/src/main/java/com/opstalk/common/event/Topics.java) | class | 토픽 이름 `order-events`, `stock-events` |
| [`EventHeaders`](../../../common/src/main/java/com/opstalk/common/event/EventHeaders.java) | class | Kafka 헤더 이름 `eventType`, `traceId`. 본문을 파싱하지 않고 필터링·로그를 하기 위해서이다 |
| [`AggregateTypes`](../../../common/src/main/java/com/opstalk/common/event/AggregateTypes.java) | class | 봉투의 `aggregateType` 값 `ORDER`, `STOCK` |
| [`Snapshot`](../../../common/src/main/java/com/opstalk/common/event/Snapshot.java) | record | 재고 변경 직후 수치 `onHand`·`reserved`·`available`(= 실재고 − 예약)·`stockVersion` |
| [`EventFormatException`](../../../common/src/main/java/com/opstalk/common/event/EventFormatException.java) | Exception | 이벤트 JSON 이 계약과 맞지 않아 읽거나 쓸 수 없을 때 |
| [`EventAutoConfiguration`](../../../common/src/main/java/com/opstalk/common/event/EventAutoConfiguration.java) | AutoConfig | 모든 서비스에 `EnvelopeReader` 빈을 등록한다 |

| 봉투 필드 | 뜻 |
|---|---|
| `eventId` | 중복 제거 기준 |
| `eventType`, `schemaVersion` | 이벤트 이름과 버전 |
| `occurredAt` | 발생 시각 |
| `aggregateType`, `aggregateId` | 어떤 주문·재고의 이벤트인지 |
| `traceId`, `operatorId` | 추적 ID, 작업한 운영자 |
| `payload` | 이벤트별 내용 (1.2) |

**이벤트 이름은 바꾸지 않는다.** 뜻이 달라지면 새 이벤트를 추가한다.

**재고 이벤트는 순서가 바뀔 수 있어 받는 쪽은 `stockVersion` 이 더 큰 것만 반영한다.** `Snapshot` 에 버전을 함께 싣는 이유이다.

### 1.2 페이로드와 enum

| 폴더 | 종류 | 파일 |
|---|---|---|
| `event/payload/` (11) | record | 주문 6개: `OrderCreatedPayload`, `OrderConfirmedPayload`, `OrderStockShortPayload`, `OrderShippedPayload`, `OrderCancelledPayload`, `OrderRetryRequestedPayload` |
| | | 재고 5개: `StockReservedPayload`, `StockReserveFailedPayload`, `StockReleasedPayload`, `StockShippedPayload`, `StockReceivedPayload` |
| `event/type/` (5) | enum | 이벤트와 API 가 함께 쓰는 값 (아래 표) |

| enum | 값 |
|---|---|
| `OrderStatus` | 상태 6개 |
| `OrderChannel` | `MANUAL`, `EXTERNAL` |
| `CancelReason` | `OPERATOR`, `TIMEOUT` |
| `StockShortReason` | `INSUFFICIENT`, `UNKNOWN_SKU` |
| `CustomerGrade` | `PRIORITY`, `NORMAL` |

> 페이로드 필드의 뜻은 [04](../../04-event-contract.md) 4·5장이 원본이다.

## 2. `outbox/` — 이벤트 발행

파일 6개이다. 업무 변경과 이벤트 기록을 한 트랜잭션에 묶고, 커밋된 기록만 따로 발행한다 ([ADR-0004](../../adr/0004-transactional-outbox.md), [07 8장](../../07-concurrency-idempotency.md)).

```
업무 TX: 업무 변경 + OutboxAppender.append ─▶ 커밋 ─▶ OutboxRelay (0.5초마다) ─▶ Kafka ─▶ published_at 기록
```

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`OutboxAppender`](../../../common/src/main/java/com/opstalk/common/outbox/OutboxAppender.java) | class | `append(...)`: 보낼 이벤트를 현재 트랜잭션에서 `outbox` 테이블에 기록한다. 롤백되면 기록도 사라진다 |
| [`OutboxRelay`](../../../common/src/main/java/com/opstalk/common/outbox/OutboxRelay.java) | class | 미발행 행을 id 순서로 잠가(`FOR UPDATE SKIP LOCKED`) 묶음을 모두 보낸 뒤 응답을 한꺼번에 확인하고, 앞에서부터 연달아 성공한 행의 `published_at` 을 한 번에 기록한다. 배치가 가득 차면 쉬지 않고 다음 배치를 보낸다(한 주기 최대 `max-drain`) |
| [`OutboxCleanupScheduler`](../../../common/src/main/java/com/opstalk/common/outbox/OutboxCleanupScheduler.java) | class | 매일 04시에 발행 후 보관 기간(기본 7일)이 지난 행을 지운다. 미발행 행은 지우지 않는다 |
| [`OutboxProperties`](../../../common/src/main/java/com/opstalk/common/outbox/OutboxProperties.java) | Properties | `opstalk.outbox.*` 설정 값 (아래 표) |
| [`OutboxAutoConfiguration`](../../../common/src/main/java/com/opstalk/common/outbox/OutboxAutoConfiguration.java) | AutoConfig | `opstalk.outbox.enabled: true` 인 서비스에 위 세 가지를 붙인다. Micrometer 가 있으면 `OutboxMetrics` 도 붙인다 |
| [`OutboxMetrics`](../../../common/src/main/java/com/opstalk/common/outbox/OutboxMetrics.java) | MeterBinder | 미발행 행 수 `opstalk.outbox.unpublished`, 가장 오래 기다린 시간 `opstalk.outbox.oldest.age`. Prometheus 가 수집할 때 조회한다 ([11 9.1](../../11-infra-local.md)) |

**전송에 실패하면 사유를 남기고 그 자리에서 멈춘다.** 실패한 행을 건너뛰고 다음 행을 보내면 같은 주문의 이벤트 순서가 뒤집힌다.

| 설정 키 | 기본값 | 비고 |
|---|---|---|
| `enabled` | — | 켤 서비스만 `true` |
| `batch-size` | 100 | |
| `send-timeout` | 5초 | |
| `retention` | 7일 | |
| `max-drain` | 5초 | 배치가 가득 차서 이어 보내는 한 주기의 상한. 스케줄러 스레드를 다른 `@Scheduled` 작업과 나눠 쓰기 때문 |
| `poll-interval`, `cleanup-cron` | — | `OutboxProperties` 가 아니라 `@Scheduled` 가 직접 읽는다 |

## 3. `inbox/` — 수신 중복 막기

파일 2개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`InboxGuard`](../../../common/src/main/java/com/opstalk/common/inbox/InboxGuard.java) | class | `tryMarkProcessed(envelope)`: `processed_events` 에 `eventId` 를 넣고, 이미 있으면 `false` 를 돌려준다 |
| [`InboxAutoConfiguration`](../../../common/src/main/java/com/opstalk/common/inbox/InboxAutoConfiguration.java) | AutoConfig | DB 를 쓰는 서비스에 `InboxGuard` 를 등록한다 |

**`InboxGuard` 는 리스너가 부르는 `application` 서비스 메서드의 첫 줄에서, 같은 트랜잭션으로 부른다** ([ADR-0005](../../adr/0005-inbox-dedup.md)). 부를 때만 테이블을 쓰므로 리스너가 없는 서비스에는 영향이 없다.

## 4. `idempotency/` — 쓰기 API 멱등 키

파일 8개이다. 장치 4개와 예외 4개로 나뉜다. 같은 `Idempotency-Key` 로 다시 오면 업무를 다시 하지 않고 처음 응답을 돌려준다 ([ADR-0014](../../adr/0014-idempotency-key-everywhere.md), [07 7장](../../07-concurrency-idempotency.md)).

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`IdempotencyExecutor`](../../../common/src/main/java/com/opstalk/common/idempotency/IdempotencyExecutor.java) | class | `execute(key, request, body, responseType, 업무)`. 업무와 같은 트랜잭션에서 아래 흐름을 따른다. 키는 최대 100자이다 |
| [`IdempotencyCleaner`](../../../common/src/main/java/com/opstalk/common/idempotency/IdempotencyCleaner.java) | class | 보관 기간(기본 24시간)이 지난 기록을 지운다. 여러 인스턴스가 함께 돌아도 안전하다 |
| [`IdempotencyProperties`](../../../common/src/main/java/com/opstalk/common/idempotency/IdempotencyProperties.java) | Properties | `opstalk.idempotency.*`: `enabled`, `retention`, `cleanup-interval`, `lock-timeout`(첫 요청이 끝나길 기다리는 한도) |
| [`IdempotencyAutoConfiguration`](../../../common/src/main/java/com/opstalk/common/idempotency/IdempotencyAutoConfiguration.java) | AutoConfig | `enabled=true` 인 서비스에 위 두 가지를 등록한다 |

`IdempotencyExecutor` 의 흐름은 세 갈래이다.

```
[처음 온 키]       키 행 넣기 (ON CONFLICT DO NOTHING) ─▶ 업무 실행 ─▶ 응답 저장
[처리 중인 키]     첫 요청이 끝나길 lock-timeout 까지 기다린다
[이미 끝난 키]     저장한 응답 + Idempotent-Replayed 헤더 (경로·본문이 다르면 422)
```

| 예외 | HTTP | 언제 |
|---|---|---|
| [`IdempotencyKeyRequiredException`](../../../common/src/main/java/com/opstalk/common/idempotency/IdempotencyKeyRequiredException.java) | 400 | 헤더가 없을 때 |
| [`InvalidIdempotencyKeyException`](../../../common/src/main/java/com/opstalk/common/idempotency/InvalidIdempotencyKeyException.java) | 400 | 키가 너무 길 때 |
| [`IdempotencyKeyReusedException`](../../../common/src/main/java/com/opstalk/common/idempotency/IdempotencyKeyReusedException.java) | 422 | 같은 키로 다른 요청이 왔을 때 |
| [`IdempotencyInProgressException`](../../../common/src/main/java/com/opstalk/common/idempotency/IdempotencyInProgressException.java) | 409 | 같은 키의 첫 요청이 아직 처리 중일 때 |

## 5. `web/` — 에러 형식과 요청 공통 처리

파일 10개이다. 에러 처리 6개와 요청 공통 처리 4개로 나뉜다. 에러 응답 모양의 원본은 [06 1.3](../../06-api-spec.md)이다.

### 5.1 에러 처리

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`ErrorCode`](../../../common/src/main/java/com/opstalk/common/web/ErrorCode.java) | enum | 에러 코드 21개. 06 1.3 표와 1:1 이다 |
| [`BusinessException`](../../../common/src/main/java/com/opstalk/common/web/BusinessException.java) | Exception | 업무 예외의 부모. 코드·메시지·`details` 를 담는다 |
| [`ErrorResponse`](../../../common/src/main/java/com/opstalk/common/web/ErrorResponse.java) | record | 모든 서비스의 에러 본문 `{code, message, traceId, details}` |
| [`GlobalExceptionHandler`](../../../common/src/main/java/com/opstalk/common/web/GlobalExceptionHandler.java) | RestControllerAdvice | 업무 예외, 검증 실패(`details.fields`), 그 밖의 예외를 모두 `ErrorResponse` 로 바꾼다 |
| [`ErrorResponseController`](../../../common/src/main/java/com/opstalk/common/web/ErrorResponseController.java) | Controller | 컨트롤러 밖(필터, 서블릿 컨테이너)에서 난 오류도 같은 형식으로 바꾼다. Spring Boot 기본 `/error` 응답을 대신한다 |
| [`ErrorCodes`](../../../common/src/main/java/com/opstalk/common/web/ErrorCodes.java) | class | 업무 예외가 아닌 오류의 HTTP 상태를 `ErrorCode` 로 바꾼다. Gateway 도 쓴다 |

**`ErrorCode` 는 HTTP 상태를 숫자로 둔다.** common 이 Spring Web 에 의존하지 않게 하기 위해서이다. 새 코드는 06 문서부터 추가한다.

**`GlobalExceptionHandler` 는 가장 낮은 우선순위이다.** 서비스가 자기 처리기를 두면 그쪽이 먼저 받는다.

### 5.2 요청 공통 처리

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`OperatorContext`](../../../common/src/main/java/com/opstalk/common/web/OperatorContext.java) | class | 요청한 운영자 ID. Gateway 가 JWT 에서 꺼내 `X-Operator-Id` 로 넘긴 값이다. `current()`, `require()` |
| [`PageResponse`](../../../common/src/main/java/com/opstalk/common/web/PageResponse.java) | record | 모든 목록 API 의 응답 `{content, page, size, totalElements}` ([06 1.4](../../06-api-spec.md)) |
| [`TraceIdFilter`](../../../common/src/main/java/com/opstalk/common/web/TraceIdFilter.java) | class | 요청마다 traceId 를 연다. `X-Trace-Id` 를 이어 쓰거나 새로 만들어 로그 MDC 와 응답 헤더에 넣는다. error dispatch 때도 같은 값이다 |
| [`WebAutoConfiguration`](../../../common/src/main/java/com/opstalk/common/web/WebAutoConfiguration.java) | AutoConfig | 서블릿 기반 서비스(Gateway 를 뺀 전부)에 위 처리기·필터를 붙인다 |

> `OperatorContext` 는 HTTP 요청 스레드에서만 값이 있다. 리스너는 이벤트의 `operatorId` 를 쓴다.

## 6. `kafka/` · `trace/` · 그 밖

파일 4개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`kafka/CommonKafkaAutoConfiguration`](../../../common/src/main/java/com/opstalk/common/kafka/CommonKafkaAutoConfiguration.java) | AutoConfig | 리스너 공통 오류 처리. 예외면 1초 간격으로 3번 다시 시도하고, 그래도 실패하면 ERROR 로그를 남기고 다음 레코드로 넘어간다 |
| [`kafka/KafkaDefaultsEnvironmentPostProcessor`](../../../common/src/main/java/com/opstalk/common/kafka/KafkaDefaultsEnvironmentPostProcessor.java) | class | 모든 서비스의 Kafka 기본값(리스너 동시성 3 포함)을 가장 낮은 우선순위로 넣는다. `spring.factories` 로 등록한다 |
| [`trace/TraceContext`](../../../common/src/main/java/com/opstalk/common/trace/TraceContext.java) | class | 현재 스레드의 traceId (MDC 키 `traceId`). outbox 가 이 값을 봉투에 싣는다 |
| [`package-info`](../../../common/src/main/java/com/opstalk/common/package-info.java) | — | 모듈 설명 주석 |

**Kafka 기본값은 common 이 넣고, 서비스 yml 에는 `bootstrap-servers` 와 `group-id` 만 둔다.** 기본값은 `acks=all`·멱등 프로듀서, 자동 커밋 끔·`ack-mode`, `auto-offset-reset` 이다.

**traceId 는 HTTP 에서는 필터가 열고, 리스너·스케줄러는 직접 연다.** 직접 열 때는 `try (var ignored = TraceContext.open(id))` 를 쓴다.

> 재시도에도 실패한 레코드를 따로 모으는 DLQ 는 확장 범위이다.

## 7. 테스트에서 쓰는 것

`src/main` 밖의 파일 1개이다. `common/src/testFixtures/java/com/opstalk/common/EventFixtures.java` 는 서비스 테스트에서 이벤트 봉투를 만들 때 쓴다 (`testFixtures(project(':common'))`, [13 7.1](../../13-testing.md)).

## 더 보기

[패키지 안내서](README.md) · [04 이벤트 계약](../../04-event-contract.md) · [07 동시성·멱등성](../../07-concurrency-idempotency.md) · [06 1장 공통 규칙](../../06-api-spec.md)
