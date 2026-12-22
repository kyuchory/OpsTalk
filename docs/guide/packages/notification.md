# notification-service 패키지

> 알림 서비스의 패키지 5개와 파일 17개가 각각 무슨 일을 하는지 정리한 문서이다. 파일을 열었을 때 찾아보는 사전 역할을 하며, 흐름과 규칙은 [알림 서비스 안내서](../services/notification.md)가 맡는다.
>
> 경로 기준: `notification-service/src/main/java/com/opstalk/notification/` · 파일 17개 · 담당 사람 1

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 어떤 이벤트가 알림이 되는가? | 주문 이벤트 5종과 `StockReceived`, 모두 6종이다. 나머지는 알림을 만들지 않는다 | 2.1 |
| 알림은 언제 화면으로 나가는가? | 저장 트랜잭션이 커밋된 뒤에 나간다 | 2.1 |
| 화면이 끊겼다 다시 붙으면 어떻게 되는가? | `Last-Event-ID` 이후 알림을 먼저 보내고 실시간 전송을 이어 간다 | 2.2 |
| 연결은 왜 저절로 끊기지 않는가? | 25초마다 하트비트 주석을 보낸다 | 4장 |

### 핵심 규칙

이 모듈의 파일은 아래 규칙 세 가지를 지킨다.

**1. 알림은 커밋된 뒤에만 보낸다.**

`NotificationService` 는 저장한 뒤 Spring 이벤트 `NotificationSaved` 를 남기기만 하고, `NotificationStream.onSaved` 가 `AFTER_COMMIT` 에 받아 보낸다. 저장 전에 보내면 저장이 롤백됐는데 화면에는 알림이 떠 있는 일이 생긴다.

**2. 같은 알림을 한 화면에 두 번 보내지 않는다.**

`SseConnection` 이 최근에 보낸 id 1,000개를 기억하고, 그 안에 있는 알림은 건너뛴다. 재연결 때의 재전송과 실시간 전송이 겹쳐도 화면에는 한 번만 뜬다. "마지막 id 이하면 건너뜀"으로 거르지 않는다. 리스너가 3스레드라 커밋 순서가 id 순서와 다르기 때문이다 ([트러블슈팅 12](../../troubleshooting/12-sse-out-of-order-drop.md)).

**3. 운영자를 구분하지 않는다.**

모든 화면이 같은 알림을 받는다. 인증은 Gateway 가 끝낸 뒤 넘기므로 이 서비스는 운영자를 보지 않는다.

### 전체 그림

![notification-service 패키지](../../diagrams/notification-packages.png)

경로는 세 가지이다.

```
[이벤트 수신]  order-events·stock-events ─▶ NotificationEventListener ─▶ NotificationService (저장, TX)
[실시간 전송]  커밋 ─▶ NotificationStream.onSaved ─▶ 연결된 모든 SseConnection
[화면 요청]    api/NotificationController ─▶ NotificationService.findAfter / NotificationStream.connect
```

| 패키지 | 하는 일 | 하지 않는 일 | 의존하는 곳 (`import`) |
|---|---|---|---|
| `api` | 목록 조회와 SSE 연결 요청을 받는다 | 운영자 확인 (Gateway 가 한다) | `application`, `domain`(응답의 `NotificationLevel`) |
| `application` | 이벤트를 알림으로 바꿔 저장하고, 커밋 뒤 SSE 로 보낸다 | — | `domain`, `infra`, `config`(SSE 설정 값), `common.event`·`inbox`·`trace` |
| `domain` | 알림 엔티티와 값 | 다른 계층 참조 | 없음 |
| `infra` | DB 조회, 하트비트 주기 | 전송 판단 (스케줄러는 깨우기만 한다) | `domain`, `application`(하트비트 스케줄러) |
| `config` | SSE 설정 값, `Clock` | — | — |

> 그림의 점선(`infra` → `application`)은 하트비트 스케줄러가 `NotificationStream` 을 부르는 방향이다. 이유는 [패키지 안내서 2장](README.md#2-서비스-안의-계층-규칙)에 있다.

## 1. `api/` — HTTP·SSE 입구

파일 2개이다.

| 파일 | 경로 | 하는 일 |
|---|---|---|
| [`NotificationController`](../../../notification-service/src/main/java/com/opstalk/notification/api/NotificationController.java) | `GET /notifications?afterId=&limit=` | 알림 목록 (기본 50개) |
| | `GET /notifications/stream` | SSE 연결. `Last-Event-ID` 헤더가 있으면 그 뒤부터 이어 받는다 |
| `api/response/` (1) | — | `NotificationResponse`: 목록 응답 항목. SSE `data` 와 같은 모양이다 |

> API 계약의 원본은 [06 5장](../../06-api-spec.md)이다.

## 2. `application/` — 수신, 저장, 전송

파일 6개이다. 수신·저장 쪽 3개와 전송 쪽 2개, 화면용 record 1개로 나뉜다.

### 2.1 수신과 저장

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`NotificationEventListener`](../../../notification-service/src/main/java/com/opstalk/notification/application/NotificationEventListener.java) | Kafka 리스너 | `order-events`·`stock-events` 를 모두 구독한다 (그룹 `notification-service`). 봉투를 풀어 `NotificationService` 로 넘기기만 한다 |
| [`NotificationService`](../../../notification-service/src/main/java/com/opstalk/notification/application/NotificationService.java) | Service | `handle`: 수신 기록(inbox) → 문구 만들기 → 저장 → `NotificationSaved` 발행. `findAfter`: 목록·재연결용 조회 |
| [`NotificationMessages`](../../../notification-service/src/main/java/com/opstalk/notification/application/NotificationMessages.java) | Component | 이벤트를 알림 문구와 레벨로 바꾼다 |

**알림이 되는 이벤트는 6종뿐이다.** `OrderConfirmed`, `OrderStockShort`, `OrderCancelled`, `OrderShipped`, `OrderRetryRequested`, `StockReceived` 이다. 그 밖의 이벤트(`OrderCreated`, 재고 예약 결과 등)는 `NotificationMessages` 가 빈 값을 돌려주고 알림을 만들지 않는다.

**처리 중 예외가 나면 공통 에러 핸들러가 1초 간격으로 3번 다시 시도한다.** 알림 서비스가 멈춰도 오프셋이 그대로라 다시 켜면 밀린 이벤트를 이어서 받는다.

> 이벤트별 문구와 레벨의 원본은 [06 5장](../../06-api-spec.md) 표이다.

### 2.2 전송

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`NotificationStream`](../../../notification-service/src/main/java/com/opstalk/notification/application/NotificationStream.java) | Service | 접속 중인 SSE 연결을 관리한다. `connect`, `onSaved`(커밋 뒤 모든 연결로 전송), `heartbeat`, `closeAll`(서버 종료 시) |
| [`SseConnection`](../../../notification-service/src/main/java/com/opstalk/notification/application/SseConnection.java) | class | 화면 하나의 연결. 최근에 보낸 id 1,000개를 기억한다 |
| `application/view/` (1) | record | `NotificationView`: 화면에 보내는 알림. SSE `data` 와 목록 응답이 같은 모양이다 |

**재연결은 연결을 먼저 등록하고 나서 놓친 알림을 보낸다.** 순서를 거꾸로 하면 재전송 조회와 등록 사이에 생긴 알림을 놓친다. 먼저 등록해서 생기는 중복은 `SseConnection` 이 거른다.

## 3. `domain/` — 알림 엔티티와 값

파일 3개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`Notification`](../../../notification-service/src/main/java/com/opstalk/notification/domain/Notification.java) | Entity | 알림 한 건. 만든 뒤 바뀌지 않는다. `id` 를 SSE 이벤트 id 로 쓴다 |
| [`NotificationDraft`](../../../notification-service/src/main/java/com/opstalk/notification/domain/NotificationDraft.java) | record | 이벤트에서 뽑은 알림 내용. 저장 전 값이다 |
| [`NotificationLevel`](../../../notification-service/src/main/java/com/opstalk/notification/domain/NotificationLevel.java) | enum | `INFO`·`SUCCESS`·`WARN`. 화면에서 색으로 구분한다 |

## 4. `infra/` — DB 접근, 하트비트

파일 2개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`NotificationRepository`](../../../notification-service/src/main/java/com/opstalk/notification/infra/NotificationRepository.java) | interface (JPA) | `findByIdGreaterThanOrderByIdDesc(afterId, limit)`: 어떤 id 이후의 최신 알림 |
| [`NotificationHeartbeatScheduler`](../../../notification-service/src/main/java/com/opstalk/notification/infra/NotificationHeartbeatScheduler.java) | Component | 25초마다 `NotificationStream.heartbeat()` 를 불러 `: ping` 주석을 보낸다 |

**하트비트는 프록시가 조용한 연결을 끊지 않게 하려고 보낸다.** 알림이 한동안 없으면 중간 프록시가 유휴 연결로 보고 끊을 수 있다.

## 5. `config/` 와 진입점

파일 4개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`NotificationProperties`](../../../notification-service/src/main/java/com/opstalk/notification/config/NotificationProperties.java) | Properties | `notification.*` 설정 값 3개 (아래 표) |
| [`NotificationConfig`](../../../notification-service/src/main/java/com/opstalk/notification/config/NotificationConfig.java) | Config | 위 설정 값 등록, `@EnableScheduling` |
| [`ClockConfig`](../../../notification-service/src/main/java/com/opstalk/notification/config/ClockConfig.java) | Config | 주입받는 `Clock`. DB `TIMESTAMPTZ` 에 맞춰 마이크로초로 자른다 |
| [`NotificationServiceApplication`](../../../notification-service/src/main/java/com/opstalk/notification/NotificationServiceApplication.java) | class | Spring Boot 진입점 |

| 설정 키 | 기본값 | 뜻 |
|---|---|---|
| `stream-timeout` | 30분 | 연결 유지 시간. 지나면 서버가 끊고 브라우저가 다시 연결한다 |
| `heartbeat-interval` | 25초 | 하트비트 주기 |
| `replay-limit` | 100개 | 재연결 때 돌려주는 최근 알림 최대 수 |

## 더 보기

[알림 서비스 안내서](../services/notification.md) · [패키지 안내서](README.md) · [06 5장 알림 API](../../06-api-spec.md) · [05 8장 알림 서비스 중단](../../05-saga-flows.md)
