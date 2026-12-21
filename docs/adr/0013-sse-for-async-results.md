# ADR-0013. 비동기 결과와 채팅은 SSE

| 상태 | 날짜 | 분류 | 출처 |
|---|---|---|---|
| 채택 | 2026-12-01 | 구조 | 00 D15·D16, 06 5·6장 |

## 맥락

주문 확정은 이벤트로 나중에 정해지고([ADR-0002](0002-events-for-state-rest-for-reads.md)), 채팅 답변은 토큰 단위로 흘려보내야 기다림이 짧게 느껴집니다.

## 결정

- 알림 서비스가 이벤트를 알림으로 저장하고 화면에 SSE 로 보냅니다. 재연결하면 `Last-Event-ID` 이후 알림을 다시 받습니다.
- 채팅은 질문 POST 의 응답을 SSE 로 스트리밍합니다(`token`, `tool`, `action`, `done`).

## 검토한 대안

- 양방향 채널: 서버 → 화면 한 방향이면 충분하다고 판단 (00 D15 이유)

## 결과와 대가

- 좋은 점: 브라우저 기본 기능과 쿠키 인증으로 충분([ADR-0016](0016-gateway-auth-jwt-cookie.md))
- 대가: 인스턴스가 하나라는 전제(여러 대면 Redis Pub/Sub 등 필요, 00 3장 범위 밖)
- 대가: 연결이 끊기는 것은 정상 상황이라 오류 로그로 남기지 않음(변경 이력 v0.10.8)

## 더 볼 곳

- [`NotificationStream.java`](../../notification-service/src/main/java/com/opstalk/notification/application/NotificationStream.java)
- [`ChatOrchestrator.java`](../../agent-service/src/main/java/com/opstalk/agent/chat/ChatOrchestrator.java)
