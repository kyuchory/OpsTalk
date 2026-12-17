# 알림 서비스 (notification-service)

> 주문·재고 이벤트를 **사람이 읽는 알림 한 줄**로 바꿔 저장하고, 접속한 화면에 SSE 로 실시간으로 보냅니다. 이 서비스가 멈춰도 주문 처리는 계속되고, 다시 켜면 밀린 알림을 이어서 만듭니다.
>
> 포트 8083 · 스키마 `notification_svc` · 담당 이민준 · 기준 2026-12-17 develop

## 1. 한눈에

| 하는 일 | 하지 않는 일 |
|---|---|
| `order-events`·`stock-events` 를 모두 구독 | 이벤트 발행 (구독만 함. outbox 없음) |
| 이벤트 종류별 문구·레벨(INFO·SUCCESS·WARN) 만들기 | 운영자별로 다른 알림 (모두에게 같은 알림) |
| 알림 저장 → **커밋된 뒤에만** SSE 로 전송 | 알림 읽음 처리 (없음) |
| 재연결 때 놓친 알림 다시 보내기, 목록 API | 다른 서비스 호출 |

## 2. 코드 지도

> 모든 패키지와 파일의 설명, 패키지 그림: [패키지 안내서 · notification](../packages/notification.md)

경로 기준: `notification-service/src/main/java/com/opstalk/notification/`

| 패키지 | 파일 | 요점 |
|---|---|---|
| `application` | [NotificationEventListener.java](../../../notification-service/src/main/java/com/opstalk/notification/application/NotificationEventListener.java) | 두 토픽 구독. 봉투를 풀고 traceId 를 연 뒤 넘기기만 함 |
| `application` | [NotificationService.java](../../../notification-service/src/main/java/com/opstalk/notification/application/NotificationService.java) | **①** inbox → 문구 만들기 → 저장 → `NotificationSaved` 내부 이벤트 |
| `application` | [NotificationMessages.java](../../../notification-service/src/main/java/com/opstalk/notification/application/NotificationMessages.java) | **②** 이벤트 → 문구·레벨 표. 표에 없는 이벤트는 알림을 만들지 않음 |
| `application` | [NotificationStream.java](../../../notification-service/src/main/java/com/opstalk/notification/application/NotificationStream.java) | **③** SSE 연결 목록. 커밋 후 전송, 재연결 재전송, 하트비트, 종료 시 닫기 |
| `application` | [SseConnection.java](../../../notification-service/src/main/java/com/opstalk/notification/application/SseConnection.java) | 화면 하나의 연결. 마지막으로 보낸 id 를 기억해 같은 알림을 두 번 보내지 않음 |
| `infra` | `NotificationHeartbeatScheduler.java` | 25초마다 `: ping` |
| `api` | [NotificationController.java](../../../notification-service/src/main/java/com/opstalk/notification/api/NotificationController.java) | `GET /notifications/stream`(SSE), `GET /notifications?afterId=&limit=` |

## 3. 저장에서 화면까지

![알림 저장과 SSE 전달, 재연결](../../diagrams/notification-sequence.png)

| 단계 | 코드 | 요점 |
|---|---|---|
| 01–03 | `NotificationEventListener.listen` → `NotificationService.handle` | 한 트랜잭션: `processed_events` 기록 + `notification` INSERT. `event_id` 도 UNIQUE 라 같은 이벤트로 알림이 두 개 생기지 않음 |
| 04 | `@TransactionalEventListener(AFTER_COMMIT)` → `NotificationStream.onSaved` | **커밋된 뒤에만** 보냄. 저장이 롤백됐는데 화면에 알림이 뜨는 일을 막음 |
| 05 | `SseConnection.send` | `id: <알림 id>`, `event: notification`, JSON 데이터. 끊긴 연결은 목록에서 뺌 |
| 06 | `NotificationHeartbeatScheduler` → `heartbeat()` | 25초마다 주석 한 줄. 프록시가 유휴 연결을 끊지 않게 하고, 끊긴 연결을 정리 |
| 07–09 | `NotificationStream.connect(lastEventId)` | 브라우저가 자동으로 보내는 `Last-Event-ID` 이후 알림(최대 100개)을 먼저 보냄 |

**놓치지도, 두 번 보내지도 않게 하는 순서** (`connect`):

1. 연결을 **먼저** 목록에 넣습니다. 재전송 조회와 실시간 전송 사이에 생긴 알림도 실시간 쪽으로 받기 위해서입니다.
2. 그 다음 놓친 알림을 조회해 보냅니다.
3. 두 경로로 같은 알림이 오면 `SseConnection` 이 "이미 보낸 id 이하면 건너뜀"으로 거릅니다. 리스너가 한 스레드에서 차례로 저장하므로 id 는 늘어나는 순서로만 옵니다.

**처음 연결할 때는 재전송하지 않습니다.** 화면이 목록 API(`afterId=0`, 최신 50개)로 먼저 채우고 연결하기 때문입니다 ([frontend.md 4장](frontend.md#4-알림-목록과-실시간-스트림)).

## 4. 이벤트 → 알림

| 이벤트 | 레벨 | 문구 예 |
|---|---|---|
| OrderConfirmed | SUCCESS | `□□마트 주문 1001 (A-100 20개) 확정` |
| OrderStockShort | WARN | `OO상사 주문 1003 재고 부족으로 보류 (가용 0개)` · 없는 품목이면 `등록되지 않은 품목(X-1)으로 보류` |
| OrderCancelled | INFO | 운영자 취소 `주문 1002 취소` · 시간 초과 `주문 1002 처리 시간 초과로 취소` |
| OrderShipped | SUCCESS | `주문 1001 출고 완료` |
| OrderRetryRequested | INFO | `주문 1003 재처리 요청` |
| StockReceived | INFO | `A-100 50개 입고 (가용 50)` (주문 ID 없음) |
| 그 밖 (OrderCreated, StockReserved 등) | — | 만들지 않음. 수신 기록만 남김 |

화면의 확인 카드는 이 알림의 `orderId` 로 주문 결과(확정·보류)를 찾아 보여 줍니다 ([frontend.md 3장](frontend.md#3-확인-카드와-결과-알림)). 문구 원본: [06 5장](../../06-api-spec.md)

## 5. 멈췄다 다시 켜지면

알림 서비스가 멈춰 있는 동안에도 주문·재고 서비스는 이벤트를 계속 발행합니다. 컨슈머 그룹 `notification-service` 의 오프셋이 그대로라, **다시 켜지면 멈춘 지점부터 이어 받아** 밀린 알림을 만듭니다. 화면은 SSE 가 끊기면 다시 연결하고, 재연결에 실패하면 목록 API 로 놓친 것을 채운 뒤 연결합니다.

시연에서 확인한 값: 알림 서비스를 끈 채 주문 5건이 확정됐고, 다시 켠 뒤 12초 안에 5건이 모두 화면에 도착했습니다 ([demo-runbook](../../demo-runbook.md), [05 8장](../../05-saga-flows.md), [ADR-0013](../../adr/0013-sse-for-async-results.md)).

종료할 때는 `ContextClosedEvent` 에서 열린 SSE 를 모두 닫습니다. 닫지 않으면 graceful shutdown 이 SSE 를 "처리 중인 요청"으로 보고 30초를 기다리다 `docker stop`(10초)에 강제 종료됩니다.

## 6. 지켜야 할 규칙

| 규칙 | 이유 |
|---|---|
| 같은 이벤트는 알림 1개 | `InboxGuard` + `notification.event_id UNIQUE` 두 겹 ([ADR-0005](../../adr/0005-inbox-dedup.md)) |
| 커밋 후에만 SSE 전송 | 롤백된 알림이 화면에 뜨지 않게 |
| 리스너는 넘기기만 | 로직은 서비스 계층에 (코드 규칙 [14 3.3](../../14-code-convention.md)) |
| 서버는 한 대 | 연결 목록이 메모리에 있어서. 여러 대면 연결과 알림이 서로 다른 서버에 생길 수 있음 |

## 7. 설정

| 키 | 기본값 | 뜻 |
|---|---|---|
| `notification.stream-timeout` | `PT30M` | 이 시간이 지나면 서버가 끊고 브라우저가 재연결 |
| `notification.heartbeat-interval` | `PT25S` | 하트비트 주기 |
| `notification.replay-limit` | `100` | 재연결 때 다시 보내는 최대 개수 |

## 8. 테스트 지도

`notification-service/src/test/java/com/opstalk/notification/` · 실행 `./gradlew :notification-service:test`

| 테스트 | 확인하는 것 |
|---|---|
| `application/NotificationMessagesTest` | 이벤트별 문구, 운영자 취소와 시간 초과 문구 구분, 표에 없는 이벤트 |
| `application/NotificationIntegrationTest` | Kafka 이벤트 → 저장, **같은 이벤트 두 번이면 1개**, afterId 조회 |
| `api/NotificationApiIntegrationTest` | **재연결하면 Last-Event-ID 이후를 먼저 받고 이어서 실시간**, 첫 연결은 재전송 없음, 하트비트, 종료 시 SSE 닫기 |

## 9. 고칠 때 어디를 보나

| 하고 싶은 일 | 손댈 곳 |
|---|---|
| 새 이벤트에 알림 추가 | `NotificationMessages.render` 의 switch + 메서드 하나, [06 5장](../../06-api-spec.md) 표 |
| 문구 변경 | `NotificationMessages` 각 메서드 (테스트 `NotificationMessagesTest` 도 같이) |
| 재전송 개수·주기 | `application.yml` 의 `notification.*` |

## 더 보기

[05 8장 알림 서비스 중단](../../05-saga-flows.md) · [10 6장 알림 스트림](../../10-frontend.md) · [주문](order.md) · [readModel](readmodel.md) · [프론트](frontend.md) · [전체 안내서](../README.md)
