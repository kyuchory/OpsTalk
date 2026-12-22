# 알림 서비스 (notification-service)

> 알림 서비스의 흐름과 규칙을 정리한 문서이다. 알림 서비스는 주문·재고 이벤트를 **사람이 읽는 알림 한 줄**로 바꿔 저장하고, 접속한 화면에 SSE 로 실시간으로 보낸다. 이 서비스가 멈춰도 주문 처리는 계속되고, 다시 켜면 밀린 알림을 이어서 만든다.
>
> 포트 8083 · 스키마 `notification_svc` · 담당 이민준 · 기준 2026-12-17 develop

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 이벤트가 화면에 뜨기까지 무슨 일이 일어나는가? | 수신 → 저장 트랜잭션 → 커밋 → SSE 전송 순서이다 | 3장 |
| 화면이 끊겼다 붙으면 알림을 놓치는가? | 아니다. `Last-Event-ID` 이후 알림을 먼저 받고 실시간 전송을 이어 간다 | 3장 |
| 어떤 이벤트가 알림이 되는가? | 6종이다. 나머지는 수신 기록만 남긴다 | 4장 |
| 알림 서비스가 멈추면 어떻게 되는가? | 주문 처리는 계속되고, 다시 켜면 멈춘 지점부터 이어 받는다 | 5장 |

### 핵심 규칙

**1. 알림은 커밋된 뒤에만 보낸다.**

저장이 롤백됐는데 화면에 알림이 뜨는 일을 막기 위해서이다.

**2. 같은 이벤트는 알림 1개이다.**

`InboxGuard` 와 `notification.event_id UNIQUE` 두 겹으로 막는다.

**3. 서버는 한 대이다.**

SSE 연결 목록이 메모리에 있다. 여러 대면 연결과 알림이 서로 다른 서버에 생길 수 있다.

### 전체 그림

```
[이벤트 수신]  order-events·stock-events ─▶ NotificationEventListener ─▶ NotificationService (저장 TX)
[실시간 전송]  커밋 ─▶ NotificationStream.onSaved ─▶ SseConnection.send ─▶ 화면
[재연결]       화면 (Last-Event-ID) ─▶ NotificationStream.connect ─▶ 놓친 알림 먼저 ─▶ 실시간 이어 받기
```

> 이 서비스는 이벤트를 받기만 하고 발행하지 않는다. 그래서 outbox 가 없다.

## 1. 하는 일과 하지 않는 일

하는 일 4가지와 하지 않는 일 4가지이다.

| 하는 일 | 하지 않는 일 |
|---|---|
| `order-events`·`stock-events` 를 모두 구독 | 이벤트 발행 (구독만 한다. outbox 없음) |
| 이벤트 종류별 문구·레벨(`INFO`·`SUCCESS`·`WARN`) 만들기 | 운영자별로 다른 알림 (모두에게 같은 알림) |
| 알림 저장 → **커밋된 뒤에만** SSE 로 전송 | 알림 읽음 처리 (없음) |
| 재연결 때 놓친 알림 다시 보내기, 목록 API | 다른 서비스 호출 |

## 2. 코드 지도

> 모든 패키지와 파일의 설명과 패키지 그림은 [패키지 안내서 · notification](../packages/notification.md)에 있다.

처음 읽을 파일 7개이다. ①②③ 순서로 읽으면 저장 → 문구 → 전송이 이어진다.

경로 기준: `notification-service/src/main/java/com/opstalk/notification/`

| 순서 | 패키지 | 파일 | 요점 |
|---|---|---|---|
| | `application` | [NotificationEventListener.java](../../../notification-service/src/main/java/com/opstalk/notification/application/NotificationEventListener.java) | 두 토픽 구독. 봉투를 풀고 traceId 를 연 뒤 넘기기만 한다 |
| ① | `application` | [NotificationService.java](../../../notification-service/src/main/java/com/opstalk/notification/application/NotificationService.java) | inbox → 문구 만들기 → 저장 → `NotificationSaved` 내부 이벤트 |
| ② | `application` | [NotificationMessages.java](../../../notification-service/src/main/java/com/opstalk/notification/application/NotificationMessages.java) | 이벤트 → 문구·레벨 표. 표에 없는 이벤트는 알림을 만들지 않는다 |
| ③ | `application` | [NotificationStream.java](../../../notification-service/src/main/java/com/opstalk/notification/application/NotificationStream.java) | SSE 연결 목록. 커밋 후 전송, 재연결 재전송, 하트비트, 종료 시 닫기 |
| | `application` | [SseConnection.java](../../../notification-service/src/main/java/com/opstalk/notification/application/SseConnection.java) | 화면 하나의 연결. 최근에 보낸 id 를 기억해 같은 알림을 두 번 보내지 않는다 |
| | `infra` | `NotificationHeartbeatScheduler.java` | 25초마다 `: ping` |
| | `api` | [NotificationController.java](../../../notification-service/src/main/java/com/opstalk/notification/api/NotificationController.java) | `GET /notifications/stream`(SSE), `GET /notifications?afterId=&limit=` |

## 3. 저장에서 화면까지

단계는 9개이다. 01–06 은 실시간 전송, 07–09 는 재연결이다.

![알림 저장과 SSE 전달, 재연결](../../diagrams/notification-sequence.png)

| 단계 | 코드 | 요점 |
|---|---|---|
| 01–03 | `NotificationEventListener.listen` → `NotificationService.handle` | 한 트랜잭션에서 `processed_events` 기록 + `notification` INSERT |
| 04 | `@TransactionalEventListener(AFTER_COMMIT)` → `NotificationStream.onSaved` | **커밋된 뒤에만** 보낸다 |
| 05 | `SseConnection.send` | `id: <알림 id>`, `event: notification`, JSON 데이터. 끊긴 연결은 목록에서 뺀다 |
| 06 | `NotificationHeartbeatScheduler` → `heartbeat()` | 25초마다 주석 한 줄. 프록시가 유휴 연결을 끊지 않게 하고, 끊긴 연결을 정리한다 |
| 07–09 | `NotificationStream.connect(lastEventId)` | 브라우저가 자동으로 보내는 `Last-Event-ID` 이후 알림(최대 100개)을 먼저 보낸다 |

**`event_id` 도 UNIQUE 라 같은 이벤트로 알림이 두 개 생기지 않는다.**

### 놓치지도, 두 번 보내지도 않게 하는 순서

`connect` 는 아래 세 단계를 따른다.

| 순서 | 하는 일 | 이유 |
|---|---|---|
| 1 | 연결을 **먼저** 목록에 넣는다 | 재전송 조회와 실시간 전송 사이에 생긴 알림도 실시간 쪽으로 받기 위해서이다 |
| 2 | 놓친 알림을 조회해 보낸다 | — |
| 3 | 두 경로로 같은 알림이 오면 `SseConnection` 이 "보낸 적 있는 id 면 건너뜀"으로 거른다 | 리스너가 3스레드라 id 가 순서대로 오지 않는다. "이하면 건너뜀"은 늦게 커밋된 알림을 버린다 ([트러블슈팅 12](../../troubleshooting/12-sse-out-of-order-drop.md)) |

**처음 연결할 때는 재전송하지 않는다.** 화면이 목록 API(`afterId=0`, 최신 50개)로 먼저 채우고 연결하기 때문이다 ([frontend.md 4장](frontend.md#4-알림-목록과-실시간-스트림)).

## 4. 이벤트 → 알림

알림이 되는 이벤트는 6종이다. 그 밖의 이벤트는 알림을 만들지 않고 수신 기록만 남긴다.

| 이벤트 | 레벨 | 문구 예 |
|---|---|---|
| `OrderConfirmed` | `SUCCESS` | `□□마트 주문 1001 (A-100 20개) 확정` |
| `OrderStockShort` | `WARN` | `OO상사 주문 1003 재고 부족으로 보류 (가용 0개)` |
| | | 없는 품목이면 `등록되지 않은 품목(X-1)으로 보류` |
| `OrderCancelled` | `INFO` | 운영자 취소 `주문 1002 취소` |
| | | 시간 초과 `주문 1002 처리 시간 초과로 취소` |
| `OrderShipped` | `SUCCESS` | `주문 1001 출고 완료` |
| `OrderRetryRequested` | `INFO` | `주문 1003 재처리 요청` |
| `StockReceived` | `INFO` | `A-100 50개 입고 (가용 50)` (주문 ID 없음) |
| 그 밖 (`OrderCreated`, `StockReserved` 등) | — | 만들지 않는다 |

화면의 확인 카드는 이 알림의 `orderId` 로 주문 결과(확정·보류)를 찾아 보여 준다 ([frontend.md 3장](frontend.md#3-확인-카드와-결과-알림)).

> 문구의 원본은 [06 5장](../../06-api-spec.md)이다.

## 5. 멈췄다 다시 켜지면

**다시 켜지면 멈춘 지점부터 이어 받아 밀린 알림을 만든다.** 알림 서비스가 멈춰 있는 동안에도 주문·재고 서비스는 이벤트를 계속 발행하고, 컨슈머 그룹 `notification-service` 의 오프셋은 그대로 남아 있기 때문이다.

화면은 SSE 가 끊기면 다시 연결한다. 재연결에 실패하면 목록 API 로 놓친 것을 채운 뒤 연결한다.

| 시연에서 확인한 값 | 결과 |
|---|---|
| 알림 서비스를 끈 채 주문 5건 확정 | 다시 켠 뒤 12초 안에 5건이 모두 화면에 도착 |

**종료할 때는 `ContextClosedEvent` 에서 열린 SSE 를 모두 닫는다.** 닫지 않으면 graceful shutdown 이 SSE 를 "처리 중인 요청"으로 보고 30초를 기다리다, `docker stop`(10초)에 강제 종료된다.

> 근거는 [demo-runbook](../../demo-runbook.md), [05 8장](../../05-saga-flows.md), [ADR-0013](../../adr/0013-sse-for-async-results.md)이다.

## 6. 지켜야 할 규칙

규칙 4개이다.

| 규칙 | 이유 |
|---|---|
| 같은 이벤트는 알림 1개 | `InboxGuard` + `notification.event_id UNIQUE` 두 겹 ([ADR-0005](../../adr/0005-inbox-dedup.md)) |
| 커밋 후에만 SSE 전송 | 롤백된 알림이 화면에 뜨지 않게 한다 |
| 리스너는 넘기기만 | 로직은 서비스 계층에 둔다 (코드 규칙 [14 3.3](../../14-code-convention.md)) |
| 서버는 한 대 | 연결 목록이 메모리에 있다. 여러 대면 연결과 알림이 서로 다른 서버에 생길 수 있다 |

## 7. 설정

키 3개이다.

| 키 | 기본값 | 뜻 |
|---|---|---|
| `notification.stream-timeout` | `PT30M` | 이 시간이 지나면 서버가 끊고 브라우저가 재연결한다 |
| `notification.heartbeat-interval` | `PT25S` | 하트비트 주기 |
| `notification.replay-limit` | `100` | 재연결 때 다시 보내는 최대 개수 |

## 8. 테스트 지도

테스트 클래스 3개이다. 경로는 `notification-service/src/test/java/com/opstalk/notification/`, 실행은 `./gradlew :notification-service:test` 이다.

| 테스트 | 확인하는 것 |
|---|---|
| `application/NotificationMessagesTest` | 이벤트별 문구, 운영자 취소와 시간 초과 문구 구분, 표에 없는 이벤트 |
| `application/NotificationIntegrationTest` | Kafka 이벤트 → 저장, **같은 이벤트 두 번이면 1개**, afterId 조회 |
| `api/NotificationApiIntegrationTest` | **재연결하면 Last-Event-ID 이후를 먼저 받고 이어서 실시간**, 첫 연결은 재전송 없음, 하트비트, 종료 시 SSE 닫기 |

## 9. 고칠 때 어디를 보나

하고 싶은 일 3가지이다.

| 하고 싶은 일 | 손댈 곳 |
|---|---|
| 새 이벤트에 알림 추가 | `NotificationMessages.render` 의 switch + 메서드 하나, [06 5장](../../06-api-spec.md) 표 |
| 문구 변경 | `NotificationMessages` 각 메서드 (테스트 `NotificationMessagesTest` 도 같이) |
| 재전송 개수·주기 | `application.yml` 의 `notification.*` |

## 더 보기

[05 8장 알림 서비스 중단](../../05-saga-flows.md) · [10 6장 알림 스트림](../../10-frontend.md) · [주문](order.md) · [readModel](readmodel.md) · [프론트](frontend.md) · [전체 안내서](../README.md)
