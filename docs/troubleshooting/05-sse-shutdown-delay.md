# 05. 알림 서비스 종료가 30초 걸린다

> 분야: 운영·SSE · 서비스: 알림 · 해결: [#33](https://github.com/kyuchory/OpsTalk/pull/33) (2026-12-14) · 코드: [`NotificationStream.closeAll`](../../notification-service/src/main/java/com/opstalk/notification/application/NotificationStream.java)

## 0. 한눈에 보기

| 질문 | 한 줄 답 |
|---|---|
| 무엇이 문제였나 | 알림 서비스를 끌 때마다 30초를 기다렸고, Docker 에서는 강제 종료(SIGKILL)됐다 |
| 왜 생겼나 | graceful shutdown 이 열린 SSE 연결(최대 30분)을 처리 중인 요청으로 보고 기다렸다 |
| 어떻게 고쳤나 | 종료가 시작되면(`ContextClosedEvent`) 열린 SSE 연결을 모두 닫는다 |
| 어떻게 확인했나 | 종료 로그가 `still running after timeout of 30000ms` 에서 `Graceful shutdown complete` 로 바뀌었다 |

## 1. 증상

CI 로그에 이 줄이 찍혔다.

```
ends with 1 bean still running after timeout of 30000ms: [webServerGracefulShutdown]
```

| 어디서 | 영향 |
|---|---|
| CI | 알림 서비스 테스트가 끝날 때마다 30초 지연 |
| Docker | `docker stop` 기본 대기 10초를 넘겨 SIGKILL. 장애 시연("알림 서비스 중지 → 재시작")에서 종료가 지저분함 |

## 2. 원인

Spring 의 graceful shutdown 은 처리 중인 요청이 끝나기를 최대 30초 기다린다. 알림 SSE 는 최대 30분 열려 있는 요청이라, 화면이 연결해 있으면 늘 30초를 다 채웠다.

## 3. 해결

```
[종료 시작] ContextClosedEvent ─▶ NotificationStream.closeAll() ─▶ 모든 SSE complete() ─▶ 목록 비움
[그다음]    웹 서버 graceful shutdown ─▶ 기다릴 요청 없음 ─▶ 바로 종료
```

| 결정 | 이유 |
|---|---|
| `ContextClosedEvent` 에 닫음 | 웹 서버 graceful shutdown 보다 먼저 발행된다. `@PreDestroy` 는 graceful shutdown 이 끝난 뒤라 늦다 |
| `SseConnection.close()` 는 이미 끊긴 연결이면 무시 | 화면이 먼저 끊은 연결을 다시 닫아도 문제가 없다 |

화면은 서버가 다시 뜨면 원래대로 재연결한다.

## 4. 확인

- 테스트: 연결 → `closeAll()` → 화면 쪽 스트림이 끝나고 연결 수 0
- 테스트 종료 로그: 수정 전 30초 대기, 수정 후 `Graceful shutdown complete` 바로
- 이후 #39 점검에서 알림·주문·에이전트 서비스 종료가 각 1초였다.

## 5. 남은 것

채팅 SSE(에이전트, 최대 2분)는 같은 문제가 덜해서 그대로 두었다.

> 오래 열린 연결은 서버가 먼저 닫아야 종료가 빠르다.
