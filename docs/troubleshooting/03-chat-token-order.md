# 03. 도구 앞에서 한 말이 도구 알림보다 늦게 나간다

> 분야: AI·스트리밍 · 서비스: 에이전트 · 해결: [#24](https://github.com/kyuchory/OpsTalk/pull/24) (2026-12-09) · 결정: [ADR-0022](../adr/0022-chatmodel-streaming.md) · 코드: [`ChatOrchestrator`](../../agent-service/src/main/java/com/opstalk/agent/chat/ChatOrchestrator.java)

## 0. 한눈에 보기

| 질문 | 한 줄 답 |
|---|---|
| 무엇이 문제였나 | 화면에 도구 진행 표시가 말보다 먼저 뜨고, 답이 "확인해 볼게요.가용 50개예요." 처럼 붙어서 저장됐다 |
| 왜 생겼나 | Spring AI `ChatClient` 가 모델 응답을 다른 스레드로 넘기는 사이에 도구가 먼저 실행됐다 |
| 어떻게 고쳤나 | `ChatClient` 대신 `ChatModel.stream` 을 직접 부른다 |
| 어떻게 확인했나 | 첫 토큰 앞에 0.3초 지연을 넣으면 고치기 전에는 매번 실패, 고친 뒤 3번 모두 통과 |

## 1. 증상

#22 의 CI 에서 `ReadToolsIntegrationTest > 도구_앞에서_한_말과_도구_뒤_답변은_줄을_나눠_저장한다()` 가 한 번 실패했다. 다시 돌리면 통과했다.

테스트 문제가 아니라 실제 순서 버그였다. 화면에서는 이렇게 보인다.

| 기대 | 실제 |
|---|---|
| `token, token, tool, tool, done` | `tool, tool, token, token, done` |
| "확인해 볼게요." / "가용 50개예요." 두 문단 | "확인해 볼게요.가용 50개예요." 한 문단 |

## 2. 원인

`ChatClient` 는 `ChatModelStreamAdvisor` 의 `publishOn(boundedElastic)` 으로 모델 응답을 다른 스레드에 넘겨 전달한다.

```
[모델 스레드]   "확인해 볼게요." ─▶ (다른 스레드로 넘김) ─▶ 도구 호출 ─▶ tool 이벤트 즉시 전송
[전달 스레드]                     └─▶ 화면으로 token 전송   ← 이쪽이 늦으면 순서가 뒤집힘
```

## 3. 해결

`ChatOrchestrator` 가 `ChatModel.stream` 을 직접 부른다. `ChatModel` 은 도구 앞에서 한 말을 같은 스레드에서 먼저 넘긴 다음 도구를 실행한다. Spring AI 1.0.3 소스에서 스레드를 바꾸는 곳은 도구 실행의 `subscribeOn` 하나뿐이다.

| 넘기는 것 | 어디로 |
|---|---|
| 시스템 프롬프트, 최근 기록, 질문 | `Prompt` 메시지 |
| 도구(`AgentTools` 빈), toolContext | `ToolCallingChatOptions` |
| 모델, temperature, max_tokens | application.yml 기본 옵션과 합쳐짐 |

대가가 하나 있다. advisor(대화 메모리 등)를 붙이려면 `ChatModel` 호출 앞뒤에 직접 넣어야 한다. 지금은 advisor 를 쓰지 않는다.

## 4. 확인

| 조건 | 결과 |
|---|---|
| 첫 토큰을 보내기 직전 0.3초 지연(임시 코드), 고치기 전 | 위 테스트 매번 실패 |
| 같은 지연, 고친 뒤 | 3번 모두 통과 |

지연 코드는 커밋하지 않았다.

> 한 번 실패하고 다시 돌리면 통과하는 테스트는 지연을 넣어 재현한 뒤 고친다.
