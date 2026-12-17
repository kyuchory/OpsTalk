# notification-service 패키지

> 알림 서비스의 모든 패키지와 파일입니다. 흐름과 규칙은 [알림 서비스 안내서](../services/notification.md)에 있습니다.
>
> 경로 기준: `notification-service/src/main/java/com/opstalk/notification/` · 파일 17개 · 담당 사람 1

## 1. 한눈에

![notification-service 패키지](../../diagrams/notification-packages.png)

- 이벤트는 `application/NotificationEventListener` 로 들어와 `NotificationService` 가 저장하고, **커밋된 뒤에** `NotificationStream` 이 SSE 로 보냅니다. 둘은 Spring 이벤트(`NotificationSaved`)로 이어집니다.
- 화면은 `api/NotificationController` 로 목록을 받고 스트림에 연결합니다.
- 운영자 구분이 없습니다. 모든 화면이 같은 알림을 받습니다.

| 패키지 | 의존하는 곳 (`import`) |
|---|---|
| `api` | `application`, `domain`(응답의 `NotificationLevel`) |
| `application` | `domain`, `infra`, `config`(SSE 설정 값), `common.event`·`inbox`·`trace` |
| `domain` | 없음 |
| `infra` | `domain`, `application`(하트비트 스케줄러) |

## 2. `api/` — HTTP·SSE 입구

| 파일 | 종류 | 설명 |
|---|---|---|
| [`NotificationController`](../../../notification-service/src/main/java/com/opstalk/notification/api/NotificationController.java) | Controller | `GET /notifications?afterId=&limit=`(목록, 기본 50개), `GET /notifications/stream`(SSE, `Last-Event-ID` 헤더로 이어 받기). Gateway 가 인증한 뒤 넘기므로 여기서는 운영자를 보지 않음 |
| `api/response/` (1) | record | `NotificationResponse`: 목록 응답 항목. SSE `data` 와 같은 모양 |

API 계약은 [06 5장](../../06-api-spec.md) 이 원본입니다.

## 3. `application/` — 수신 → 저장 → 커밋 후 전송

| 파일 | 종류 | 설명 |
|---|---|---|
| [`NotificationEventListener`](../../../notification-service/src/main/java/com/opstalk/notification/application/NotificationEventListener.java) | Kafka 리스너 | `order-events`·`stock-events` 를 모두 구독(그룹 `notification-service`). 봉투를 풀어 `NotificationService` 로 넘기기만 함. 실패하면 공통 에러 핸들러가 1초 간격 3번 재시도 |
| [`NotificationService`](../../../notification-service/src/main/java/com/opstalk/notification/application/NotificationService.java) | Service | `handle`: inbox → 문구 만들기 → 저장 → `NotificationSaved` 발행. `findAfter`: 목록·재연결용 조회. 저장이 롤백됐는데 화면에 알림이 뜨는 일을 막으려고 전송은 커밋 뒤로 미룸 |
| [`NotificationMessages`](../../../notification-service/src/main/java/com/opstalk/notification/application/NotificationMessages.java) | Component | 이벤트 → 알림 문구·레벨. 표에 없는 이벤트(`OrderCreated`, 재고 쪽 결과 등)는 빈 값을 돌려 알림을 만들지 않음 |
| [`NotificationStream`](../../../notification-service/src/main/java/com/opstalk/notification/application/NotificationStream.java) | Service | 접속 중인 SSE 연결 관리. `connect`(재연결이면 `Last-Event-ID` 이후 알림부터), `onSaved`(`AFTER_COMMIT` 에 모든 연결로 전송), `heartbeat`, `closeAll`(종료 시) |
| [`SseConnection`](../../../notification-service/src/main/java/com/opstalk/notification/application/SseConnection.java) | class | 화면 하나의 연결. 마지막으로 보낸 id 를 기억해 재전송과 실시간 전송이 겹쳐도 같은 알림을 두 번 보내지 않음 |
| `application/view/` (1) | record | `NotificationView`: 화면에 보내는 알림. SSE `data` 와 목록 응답이 같은 모양 |

## 4. `domain/` — 알림 엔티티와 값

| 파일 | 종류 | 설명 |
|---|---|---|
| [`Notification`](../../../notification-service/src/main/java/com/opstalk/notification/domain/Notification.java) | Entity | 알림 한 건. 만든 뒤 바뀌지 않음. `id` 를 SSE 이벤트 id 로 씀 |
| [`NotificationDraft`](../../../notification-service/src/main/java/com/opstalk/notification/domain/NotificationDraft.java) | record | 이벤트에서 뽑은 알림 내용. 저장 전 값 |
| [`NotificationLevel`](../../../notification-service/src/main/java/com/opstalk/notification/domain/NotificationLevel.java) | enum | `INFO`·`SUCCESS`·`WARN`. 화면에서 색으로 구분 |

## 5. `infra/` — DB 접근, 하트비트

| 파일 | 종류 | 설명 |
|---|---|---|
| [`NotificationRepository`](../../../notification-service/src/main/java/com/opstalk/notification/infra/NotificationRepository.java) | interface (JPA) | `findByIdGreaterThanOrderByIdDesc(afterId, limit)`: 어떤 id 이후의 최신 알림 |
| [`NotificationHeartbeatScheduler`](../../../notification-service/src/main/java/com/opstalk/notification/infra/NotificationHeartbeatScheduler.java) | Component | 25초마다 `NotificationStream.heartbeat()` 를 불러 `: ping` 주석을 보냄. 프록시 유휴 타임아웃 방지 |

## 6. `config/` 와 진입점

| 파일 | 종류 | 설명 |
|---|---|---|
| [`NotificationProperties`](../../../notification-service/src/main/java/com/opstalk/notification/config/NotificationProperties.java) | Properties | `notification.*`: `stream-timeout`(30분, 지나면 서버가 끊고 브라우저가 재연결), `heartbeat-interval`(25초), `replay-limit`(재연결 때 최대 100개) |
| [`NotificationConfig`](../../../notification-service/src/main/java/com/opstalk/notification/config/NotificationConfig.java) | Config | 위 설정 값 등록, `@EnableScheduling` |
| [`ClockConfig`](../../../notification-service/src/main/java/com/opstalk/notification/config/ClockConfig.java) | Config | 주입받는 `Clock`. DB `TIMESTAMPTZ` 에 맞춰 마이크로초로 자름 |
| [`NotificationServiceApplication`](../../../notification-service/src/main/java/com/opstalk/notification/NotificationServiceApplication.java) | class | Spring Boot 진입점 |

## 더 보기

[알림 서비스 안내서](../services/notification.md) · [패키지 안내서](README.md) · [06 5장 알림 API](../../06-api-spec.md) · [05 8장 알림 서비스 중단](../../05-saga-flows.md)
