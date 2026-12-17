# ADR-0022. 채팅 스트리밍은 ChatClient 대신 ChatModel 직접 호출

| 상태 | 날짜 | 분류 | 출처 |
|---|---|---|---|
| 채택 | 2026-12-09 | 구현 | 08 8.1, 변경 이력 v0.9.10 |

## 맥락

Spring AI ChatClient 는 모델 응답을 다른 스레드로 넘겨 전달합니다. 그사이 도구가 먼저 실행되면 도구 알림(`tool`)이 도구 앞에서 한 말(`token`)보다 먼저 화면에 나갔습니다.

## 결정

- `ChatOrchestrator` 가 `ChatModel.stream` 을 직접 부르고, 도구 호출 반복을 직접 관리합니다.

## 검토한 대안

- ChatClient 그대로: 이벤트 순서가 뒤바뀌고 문단 나눔이 빠짐 (08 8.1)

## 결과와 대가

- 좋은 점: 화면에 나가는 순서가 모델이 말한 순서와 같음
- 대가: 도구 호출 반복을 직접 구현·테스트해야 함

## 더 볼 곳

- [`ChatOrchestrator.java`](../../agent-service/src/main/java/com/opstalk/agent/chat/ChatOrchestrator.java)
- [08 8장](../08-agent-ai.md)
