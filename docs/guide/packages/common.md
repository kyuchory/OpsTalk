# common 패키지

> 모든 서비스가 함께 쓰는 계약(이벤트 모양, 에러 형식)과 신뢰성 장치(outbox, inbox, 멱등 키)입니다. 바꾸면 모든 서비스에 영향이 있으므로 **계약 PR** 로 다룹니다 ([14 1.1](../../14-code-convention.md)).
>
> 경로 기준: `common/src/main/java/com/opstalk/common/` · 파일 55개 · 담당 공동

## 1. 한눈에

패키지 구성은 [모듈 의존 그림](README.md#1-모듈-의존)에 있습니다. 여기서는 어느 서비스가 무엇을 쓰는지를 봅니다.

| 패키지 | 하는 일 | 주문 | 재고 | 알림 | readModel | 에이전트 | Gateway | 시뮬레이터 |
|---|---|:-:|:-:|:-:|:-:|:-:|:-:|:-:|
| `event` | 봉투·페이로드·enum·토픽 이름 | ● | ● | ● | ● | ● | | |
| `outbox` | 이벤트를 업무 변경과 같은 트랜잭션에 기록 → 발행 | ● | ● | | | | | |
| `inbox` | 같은 이벤트 두 번 처리 막기 | ● | ● | ● | ● | | | |
| `idempotency` | 쓰기 API 멱등 키 | ● | ● | | | ● | | |
| `web` | 에러 응답 형식, 운영자 ID, 목록 응답, traceId 필터 | ● | ● | (자동) | (자동) | ● | ● | ● |
| `kafka` | 리스너 재시도, Kafka 기본값 | (자동) | (자동) | (자동) | (자동) | (자동) | | |
| `trace` | 현재 요청·이벤트의 traceId | ● | ● | ● | ● | ● | ● | ● |

● = 코드에서 `import`, (자동) = 자동 설정으로만 붙음.

**자동 설정**: 서비스는 `common` 을 의존하기만 하면 됩니다. `META-INF/spring/…AutoConfiguration.imports` 에 등록된 6개 자동 설정이 빈을 붙이고, outbox·멱등성은 설정으로 켭니다.

| 설정 | 켠 서비스 | 필요한 테이블 |
|---|---|---|
| `opstalk.outbox.enabled: true` | 주문, 재고 | `outbox` |
| `opstalk.idempotency.enabled: true` | 주문, 재고, 에이전트 | `idempotency_record` |
| (항상) inbox | DB 를 쓰는 서비스 | `processed_events` (리스너가 부를 때만 씀) |

패키지끼리의 `import`: `outbox`·`inbox`·`kafka` → `event`, `outbox`·`kafka`·`web` → `trace`, `idempotency` → `web`.

## 2. `event/` — 이벤트 계약

이벤트의 모양은 [04 이벤트 계약](../../04-event-contract.md)이 원본이고, 이 패키지는 그 코드 표현입니다. 바꾸면 04 문서와 `EventContractTest` 를 함께 고칩니다.

| 파일 | 종류 | 설명 |
|---|---|---|
| [`EventEnvelope`](../../../common/src/main/java/com/opstalk/common/event/EventEnvelope.java) | record | 모든 이벤트를 감싸는 봉투: `eventId`(중복 제거 기준), `eventType`, `schemaVersion`, `occurredAt`, `aggregateType`·`aggregateId`, `traceId`, `operatorId`, `payload`. `payloadAs(타입)` 으로 페이로드를 꺼냄 |
| [`EnvelopeReader`](../../../common/src/main/java/com/opstalk/common/event/EnvelopeReader.java) | class | Kafka 메시지(JSON 문자열) ↔ `EventEnvelope`. 리스너는 `read(record)` 로 봉투를 풀고 `eventType` 으로 분기 |
| [`EventJson`](../../../common/src/main/java/com/opstalk/common/event/EventJson.java) | class | 이벤트 JSON 규칙(시간은 ISO-8601 문자열, 모르는 필드는 무시)을 따르는 `ObjectMapper`. Spring 밖(단위 테스트, testFixtures)에서 씀 |
| [`EventTypes`](../../../common/src/main/java/com/opstalk/common/event/EventTypes.java) | class | 이벤트 이름 상수(`OrderCreated` 등 11개). 리스너 `switch` 의 `case` 에 씀. 이름은 바꾸지 않고 새 의미면 새 이벤트를 추가 |
| [`Topics`](../../../common/src/main/java/com/opstalk/common/event/Topics.java) | class | 토픽 이름 `order-events`, `stock-events` |
| [`EventHeaders`](../../../common/src/main/java/com/opstalk/common/event/EventHeaders.java) | class | Kafka 헤더 이름 `eventType`, `traceId`. 본문을 파싱하지 않고 필터링·로그를 하기 위함 |
| [`AggregateTypes`](../../../common/src/main/java/com/opstalk/common/event/AggregateTypes.java) | class | 봉투의 `aggregateType` 값 `ORDER`, `STOCK` |
| [`Snapshot`](../../../common/src/main/java/com/opstalk/common/event/Snapshot.java) | record | 재고 변경 직후 수치 `onHand`·`reserved`·`available`(= 실재고 − 예약)·`stockVersion`. 재고 이벤트는 순서가 바뀔 수 있어 받는 쪽은 `stockVersion` 이 더 큰 것만 반영 |
| [`EventFormatException`](../../../common/src/main/java/com/opstalk/common/event/EventFormatException.java) | Exception | 이벤트 JSON 이 계약과 맞지 않아 읽거나 쓸 수 없음 |
| [`EventAutoConfiguration`](../../../common/src/main/java/com/opstalk/common/event/EventAutoConfiguration.java) | AutoConfig | 모든 서비스에 `EnvelopeReader` 빈 등록 |
| `event/payload/` (11) | record | 이벤트별 페이로드. 주문 6개(`OrderCreatedPayload`, `OrderConfirmedPayload`, `OrderStockShortPayload`, `OrderShippedPayload`, `OrderCancelledPayload`, `OrderRetryRequestedPayload`), 재고 5개(`StockReservedPayload`, `StockReserveFailedPayload`, `StockReleasedPayload`, `StockShippedPayload`, `StockReceivedPayload`). 필드 뜻은 04 4·5장 |
| `event/type/` (5) | enum | 이벤트와 API 가 함께 쓰는 값: `OrderStatus`(6개 상태), `OrderChannel`(`MANUAL`·`EXTERNAL`), `CancelReason`(`OPERATOR`·`TIMEOUT`), `StockShortReason`(`INSUFFICIENT`·`UNKNOWN_SKU`), `CustomerGrade`(`PRIORITY`·`NORMAL`) |

## 3. `outbox/` — 이벤트 발행

업무 변경과 이벤트 기록을 한 트랜잭션에 묶고, 커밋된 기록만 따로 발행합니다 ([ADR-0004](../../adr/0004-transactional-outbox.md), [07 8장](../../07-concurrency-idempotency.md)).

| 파일 | 종류 | 설명 |
|---|---|---|
| [`OutboxAppender`](../../../common/src/main/java/com/opstalk/common/outbox/OutboxAppender.java) | class | `append(...)`: 보낼 이벤트를 현재 트랜잭션에서 `outbox` 테이블에 기록. 롤백되면 기록도 사라짐. **이벤트 발행은 이 클래스로만** (`KafkaTemplate` 직접 사용 금지) |
| [`OutboxRelay`](../../../common/src/main/java/com/opstalk/common/outbox/OutboxRelay.java) | class | 0.5초마다 미발행 행을 id 순서로 잠가(`FOR UPDATE SKIP LOCKED`) 한 행씩 동기 전송 → `published_at` 기록. 실패하면 사유를 남기고 그 자리에서 멈춤(같은 주문의 순서가 뒤집히지 않게) |
| [`OutboxCleanupScheduler`](../../../common/src/main/java/com/opstalk/common/outbox/OutboxCleanupScheduler.java) | class | 발행 후 보관 기간(기본 7일)이 지난 행 삭제, 매일 04시. 미발행 행은 지우지 않음 |
| [`OutboxProperties`](../../../common/src/main/java/com/opstalk/common/outbox/OutboxProperties.java) | Properties | `opstalk.outbox.*`: `enabled`, `batch-size`(100), `send-timeout`(5초), `retention`(7일). 주기(`poll-interval`)와 정리 시각(`cleanup-cron`)은 `@Scheduled` 가 직접 읽음 |
| [`OutboxAutoConfiguration`](../../../common/src/main/java/com/opstalk/common/outbox/OutboxAutoConfiguration.java) | AutoConfig | `opstalk.outbox.enabled: true` 인 서비스에 위 세 가지를 붙임 |

## 4. `inbox/` — 수신 중복 막기

| 파일 | 종류 | 설명 |
|---|---|---|
| [`InboxGuard`](../../../common/src/main/java/com/opstalk/common/inbox/InboxGuard.java) | class | `tryMarkProcessed(envelope)`: `processed_events` 에 `eventId` 를 넣고, 이미 있으면 `false`. 리스너가 부르는 `application` 서비스 메서드의 **첫 줄**에서 같은 트랜잭션으로 호출 ([ADR-0005](../../adr/0005-inbox-dedup.md)) |
| [`InboxAutoConfiguration`](../../../common/src/main/java/com/opstalk/common/inbox/InboxAutoConfiguration.java) | AutoConfig | DB 를 쓰는 서비스에 `InboxGuard` 등록. 부를 때만 테이블을 쓰므로 리스너가 없는 서비스에도 영향 없음 |

## 5. `idempotency/` — 쓰기 API 멱등 키

같은 `Idempotency-Key` 로 다시 오면 업무를 다시 하지 않고 처음 응답을 돌려줍니다 ([ADR-0014](../../adr/0014-idempotency-key-everywhere.md), [07 7장](../../07-concurrency-idempotency.md)).

| 파일 | 종류 | 설명 |
|---|---|---|
| [`IdempotencyExecutor`](../../../common/src/main/java/com/opstalk/common/idempotency/IdempotencyExecutor.java) | class | `execute(key, request, body, responseType, 업무)`: 키 행을 먼저 넣고(`ON CONFLICT DO NOTHING`, 첫 요청이 처리 중이면 `lock-timeout` 까지 기다림), 처음이면 업무를 실행해 응답을 저장, 다시 온 요청이면 저장한 응답을 `Idempotent-Replayed` 헤더와 함께 돌려줌. 같은 키에 경로·본문이 다르면 422. 업무와 같은 트랜잭션. 키는 최대 100자 |
| [`IdempotencyCleaner`](../../../common/src/main/java/com/opstalk/common/idempotency/IdempotencyCleaner.java) | class | 보관 기간(기본 24시간)이 지난 기록 삭제. 여러 인스턴스가 함께 돌아도 안전 |
| [`IdempotencyProperties`](../../../common/src/main/java/com/opstalk/common/idempotency/IdempotencyProperties.java) | Properties | `opstalk.idempotency.*`: `enabled`, `retention`, `cleanup-interval`, `lock-timeout`(첫 요청이 끝나길 기다리는 한도) |
| [`IdempotencyAutoConfiguration`](../../../common/src/main/java/com/opstalk/common/idempotency/IdempotencyAutoConfiguration.java) | AutoConfig | `enabled=true` 인 서비스에 위 두 가지 등록 |
| [`IdempotencyKeyRequiredException`](../../../common/src/main/java/com/opstalk/common/idempotency/IdempotencyKeyRequiredException.java) | Exception | 헤더 없음 → 400 |
| [`InvalidIdempotencyKeyException`](../../../common/src/main/java/com/opstalk/common/idempotency/InvalidIdempotencyKeyException.java) | Exception | 키가 너무 김 → 400 |
| [`IdempotencyKeyReusedException`](../../../common/src/main/java/com/opstalk/common/idempotency/IdempotencyKeyReusedException.java) | Exception | 같은 키로 다른 요청 → 422 |
| [`IdempotencyInProgressException`](../../../common/src/main/java/com/opstalk/common/idempotency/IdempotencyInProgressException.java) | Exception | 같은 키의 첫 요청이 아직 처리 중 → 409 |

## 6. `web/` — 에러 형식과 요청 공통 처리

에러 응답 모양은 [06 1.3](../../06-api-spec.md) 이 원본입니다.

| 파일 | 종류 | 설명 |
|---|---|---|
| [`ErrorCode`](../../../common/src/main/java/com/opstalk/common/web/ErrorCode.java) | enum | 에러 코드 21개, 06 1.3 표와 1:1. HTTP 상태는 숫자로 둠(common 이 Spring Web 에 의존하지 않게). 새 코드는 06 문서부터 |
| [`BusinessException`](../../../common/src/main/java/com/opstalk/common/web/BusinessException.java) | Exception | 업무 예외의 부모. 코드·메시지·`details` 를 담고, 던지면 `GlobalExceptionHandler` 가 응답으로 바꿈 |
| [`ErrorResponse`](../../../common/src/main/java/com/opstalk/common/web/ErrorResponse.java) | record | 모든 서비스의 에러 본문 `{code, message, traceId, details}` |
| [`GlobalExceptionHandler`](../../../common/src/main/java/com/opstalk/common/web/GlobalExceptionHandler.java) | RestControllerAdvice | 모든 예외 → `ErrorResponse`. 업무 예외, 검증 실패(`details.fields`), 그 밖. 가장 낮은 우선순위라 서비스가 자기 처리기를 두면 그쪽이 먼저 |
| [`ErrorResponseController`](../../../common/src/main/java/com/opstalk/common/web/ErrorResponseController.java) | Controller | 컨트롤러 밖(필터, 서블릿 컨테이너)에서 난 오류도 같은 형식으로. Spring Boot 기본 `/error` 응답을 대신함 |
| [`ErrorCodes`](../../../common/src/main/java/com/opstalk/common/web/ErrorCodes.java) | class | 업무 예외가 아닌 오류의 HTTP 상태 → `ErrorCode` (Gateway 도 씀) |
| [`OperatorContext`](../../../common/src/main/java/com/opstalk/common/web/OperatorContext.java) | class | 요청한 운영자 ID. Gateway 가 JWT 에서 꺼내 `X-Operator-Id` 로 넘긴 값. `current()`, `require()`. HTTP 요청 스레드에서만 값이 있고, 리스너는 이벤트의 `operatorId` 를 씀 |
| [`PageResponse`](../../../common/src/main/java/com/opstalk/common/web/PageResponse.java) | record | 모든 목록 API 의 응답 `{content, page, size, totalElements}` ([06 1.4](../../06-api-spec.md)) |
| [`TraceIdFilter`](../../../common/src/main/java/com/opstalk/common/web/TraceIdFilter.java) | class | 요청마다 traceId 를 엶: `X-Trace-Id` 를 이어 쓰거나 새로 만들어 로그 MDC·응답 헤더에 넣음. error dispatch 때도 같은 값 |
| [`WebAutoConfiguration`](../../../common/src/main/java/com/opstalk/common/web/WebAutoConfiguration.java) | AutoConfig | 서블릿 기반 서비스(Gateway 제외 전부)에 위 처리기·필터를 붙임 |

## 7. `kafka/` · `trace/` · 그 밖

| 파일 | 종류 | 설명 |
|---|---|---|
| [`kafka/CommonKafkaAutoConfiguration`](../../../common/src/main/java/com/opstalk/common/kafka/CommonKafkaAutoConfiguration.java) | AutoConfig | 리스너 공통 오류 처리: 예외면 1초 간격 3번 재시도, 그래도 실패면 ERROR 로그 후 다음 레코드. DLQ 는 확장 범위 |
| [`kafka/KafkaDefaultsEnvironmentPostProcessor`](../../../common/src/main/java/com/opstalk/common/kafka/KafkaDefaultsEnvironmentPostProcessor.java) | class | 모든 서비스의 Kafka 기본값(`acks=all`·멱등 프로듀서, 자동 커밋 끔·`ack-mode`, `auto-offset-reset`)을 가장 낮은 우선순위로 넣음. 서비스 yml 에는 `bootstrap-servers` 와 `group-id` 만 둠. `spring.factories` 로 등록 |
| [`trace/TraceContext`](../../../common/src/main/java/com/opstalk/common/trace/TraceContext.java) | class | 현재 스레드의 traceId(MDC 키 `traceId`). HTTP 는 필터가 열고, 리스너·스케줄러는 `try (var ignored = TraceContext.open(id))` 로 직접 엶. outbox 가 이 값을 봉투에 실음 |
| [`package-info`](../../../common/src/main/java/com/opstalk/common/package-info.java) | — | 모듈 설명 주석 |

## 테스트에서 쓰는 것

`common/src/testFixtures/java/com/opstalk/common/EventFixtures.java` 는 서비스 테스트에서 이벤트 봉투를 만들 때 씁니다 (`testFixtures(project(':common'))`, [13 7.1](../../13-testing.md)).

## 더 보기

[패키지 안내서](README.md) · [04 이벤트 계약](../../04-event-contract.md) · [07 동시성·멱등성](../../07-concurrency-idempotency.md) · [06 1장 공통 규칙](../../06-api-spec.md)
