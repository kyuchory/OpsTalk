# 06. IP 로 접속하면 채팅 전송·정책 저장이 반응하지 않는다

> 분야: 프론트 · 화면: 채팅, 정책 문서, 확인 카드 · 해결: [#34](https://github.com/kyuchory/OpsTalk/pull/34) (2026-12-14) · 코드: [`utils/id.ts`](../../frontend/src/utils/id.ts)

## 0. 한눈에 보기

| 질문 | 한 줄 답 |
|---|---|
| 무엇이 문제였나 | `http://192.168.x.x:5173` 처럼 IP 로 접속하면 전송·저장 버튼이 아무 반응 없이 실패했다 |
| 왜 생겼나 | 멱등성 키를 만드는 `crypto.randomUUID()` 가 보안 컨텍스트(https, localhost)에만 있다 |
| 어떻게 고쳤나 | `newId()` 가 `randomUUID` 가 없으면 `crypto.getRandomValues` 로 같은 형식의 UUID v4 를 만든다 |
| 어떻게 확인했나 | `randomUUID` 가 없는 crypto 로 `newId()` 를 실행해 UUID v4 형식을 확인했다 |

## 1. 증상

`crypto.randomUUID is not a function` 오류로 버튼이 아무 일도 하지 않았다.

localhost 에서는 문제가 없어 그동안 드러나지 않았다. 다른 PC·노트북에서 시연하거나 Docker 배포를 IP 로 열면 해당된다.

## 2. 원인

쓰기 요청은 모두 멱등성 키를 붙인다([07](../07-concurrency-idempotency.md) 7.1). 화면은 그 키를 `crypto.randomUUID()` 로 만들었다.

| 키 | 어디서 |
|---|---|
| `clientMessageId` | 채팅 전송 (`stores/chat.ts`) |
| `Idempotency-Key` | 정책 저장 (`views/PoliciesView.vue`) |

`crypto.randomUUID()` 는 보안 컨텍스트에서만 정의된다. `http://` + IP 는 보안 컨텍스트가 아니다.

## 3. 해결

`utils/id.ts` 의 `newId()` 하나로 모았다.

| 상황 | 만드는 방법 |
|---|---|
| `crypto.randomUUID` 가 있음 | 그대로 쓴다 |
| 없음 | `crypto.getRandomValues`(어디서나 있음)로 UUID v4 형식을 만든다 |

이후 키를 만드는 곳은 모두 `newId()` 를 쓴다. 지금은 `stores/chat.ts`, `views/PoliciesView.vue`, `stores/actions.ts`(확인 카드 재시도)이다. [10](../10-frontend.md) 문서에도 적었다.

## 4. 확인

- `npm run lint && npm run format:check`, `vue-tsc --noEmit` 통과
- `randomUUID` 가 없는 crypto 로 `newId()` 실행 → `xxxxxxxx-xxxx-4xxx-[89ab]xxx-xxxxxxxxxxxx` 형식 (node 로 직접 실행)

> 브라우저 API 는 localhost 에서만 확인하지 말고, 시연할 주소(IP)로도 연다.
