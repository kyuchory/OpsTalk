# 프론트엔드 (frontend)

> 프론트엔드의 흐름과 규칙을 정리한 문서이다. 프론트엔드는 운영 담당자가 쓰는 화면이다. 채팅으로 묻고, AI 가 낸 **확인 카드**에 [예]를 누르고, 결과를 **실시간 알림**으로 받는다. 모든 요청은 Gateway 의 `/api/**` 로 가고, 인증은 HttpOnly 쿠키(JWT)가 자동으로 실린다.
>
> Vue 3 + TypeScript + Pinia · 개발 `npm run dev`(:5173) · 컨테이너 :3000 · 담당 이민준 · 기준 2026-12-17 develop

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 어떤 화면이 있는가? | 경로 5종(로그인, 채팅, 현황, 정책, 시뮬레이터)이다 | 1장 |
| 왜 SSE 연결이 두 종류인가? | 채팅은 POST 가 필요한데 브라우저 `EventSource` 는 GET 만 되기 때문이다 | 2장 |
| [예]를 누른 뒤 결과는 어떻게 카드에 붙는가? | 실행 시점 이후에 온 그 주문의 최신 알림을 항목 옆에 붙인다 | 3장 |
| 알림 연결이 끊기면 놓치는가? | 아니다. 브라우저가 `Last-Event-ID` 로 다시 붙고, 포기하면 목록 API 로 채운다 | 4장 |

### 핵심 규칙

**1. 모든 호출은 `/api/**` (같은 출처)로 보낸다.**

쿠키 인증이 자동으로 실리고, CORS 가 필요 없다 ([ADR-0016](../../adr/0016-gateway-auth-jwt-cookie.md)).

**2. 쓰기 요청에는 멱등 키를 붙인다.**

두 번 눌러도, 응답을 못 받고 다시 보내도 한 번만 실행된다 ([ADR-0014](../../adr/0014-idempotency-key-everywhere.md)).

**3. 결과를 모르는 오류에서는 서버의 최신 카드를 다시 받는다.**

화면이 짐작해서 상태를 바꾸지 않는다. 짐작하면 서버와 다른 카드가 보일 수 있다. <!-- 확인 필요: 추론으로 추가 -->

### 전체 그림

화면에서 서버까지 가는 길은 세 가지이다.

```
[일반 호출]  views·stores ─▶ api/*.ts ─▶ api/http.ts ─▶ Gateway /api/**
[채팅 답변]  stores/chat.ts ─▶ sse/chatStream.ts (POST 응답을 SSE 로) ─▶ Gateway
[실시간 알림] stores/notifications.ts ─▶ sse/notificationStream.ts (EventSource, GET) ─▶ Gateway
```

> 그림은 2장에 있다. 파일별 설명은 이 문서가 다루지 않는다.

## 1. 화면

화면은 경로 5종이다.

| 경로 | 화면 | 주로 쓰는 상태 |
|---|---|---|
| `/login` | 로그인 | `stores/auth.ts` |
| `/`, `/conversations/:id` | 운영 채팅 (대화 목록 · 채팅 + 카드 · 실시간 알림) | `chat`, `actions`, `notifications` |
| `/dashboard` | 재고·주문 현황, 보류 요약 (10초마다 다시 조회) | 없음 (`api/views.ts` 직접) |
| `/policies` | 정책 문서 편집 | 없음 (`api/policies.ts`) |
| `/simulator` | 시연용 주문 생성 | 없음 (`api/simulator.ts`) |

**로그인하지 않았으면 라우터 가드가 `/login?redirect=원래 주소` 로 보낸다.** 쓰는 중에 세션이 끝나 401 을 받아도 같은 곳으로 간다 (`main.ts` 의 `onUnauthorized`).

## 2. 구조

> 모든 패키지와 파일의 설명과 패키지 그림은 [패키지 안내서 · frontend](../packages/frontend.md)에 있다.

층 4개(화면, 상태, 통신, 타입)에 파일 8개를 먼저 본다.

![화면, 상태, 통신 모듈](../../diagrams/frontend-structure.png)

경로 기준: `frontend/src/`

| 층 | 파일 | 요점 |
|---|---|---|
| 화면 | `views/ChatView.vue` | 대화 목록 · `MessageList`(말풍선 + `ActionCard`) · `NotificationPanel` |
| 상태 | [stores/chat.ts](../../../frontend/src/stores/chat.ts) | 대화 목록, 메시지, 스트리밍 중 상태. 실패한 질문은 같은 `clientMessageId` 로 다시 보낸다 |
| 상태 | [stores/actions.ts](../../../frontend/src/stores/actions.ts) | actionId → 카드 사본. 확인·거절·실패 재시도, 결과 알림 연결 |
| 상태 | [stores/notifications.ts](../../../frontend/src/stores/notifications.ts) | 알림 목록(최대 200), 연결 상태, 주문별 최신 알림 |
| 통신 | [sse/chatStream.ts](../../../frontend/src/sse/chatStream.ts) | 질문 보내기: **POST 응답을 SSE 로** 받는다 (`fetch-event-source`) |
| 통신 | [sse/notificationStream.ts](../../../frontend/src/sse/notificationStream.ts) | 알림: 브라우저 `EventSource` (GET, 자동 재연결) |
| 통신 | [api/http.ts](../../../frontend/src/api/http.ts) | axios. `baseURL=/api`, 서버 오류는 `ApiError` 그대로, 연결 실패는 `NETWORK_ERROR` |
| 타입 | `api/types.ts` | 서버 응답 타입 (06 API 명세와 1:1) |

**SSE 가 두 종류인 이유는 HTTP 메서드이다.** 채팅은 질문 본문을 보내야 해서 POST 가 필요한데, 브라우저 `EventSource` 는 GET 만 된다. 그래서 채팅은 `fetch-event-source`, 알림은 표준 `EventSource` 를 쓴다.

> 근거는 [10 5·6장](../../10-frontend.md), [ADR-0022](../../adr/0022-chatmodel-streaming.md)이다.

## 3. 확인 카드와 결과 알림

대표 장면에서 화면이 하는 일은 6단계이다.

| # | 일어나는 일 | 코드 |
|---|---|---|
| 1 | 질문을 보내면 답이 토큰 단위로 그려지고, 도구를 쓰는 중이면 "재고 조회 중…" 을 보여 준다 | `chat.send` → `sendMessage` 의 `onToken`·`onTool` |
| 2 | 답에 카드가 있으면 말풍선 아래에 카드를 그린다 | `onAction` → `ActionCard` 가 `actions` 에 등록 |
| 3 | [예] → 버튼 잠금 → `POST /agent/actions/{id}/confirm` (멱등 키 `confirm:{actionId}`) | `actions.confirm` → `run` |
| 4 | 응답에 `followUp` 이 있으면 채팅에 AI 메시지와 **새 카드**를 이어 붙인다 (입고 → 재처리 제안) | `ActionCard` emit → `chat.appendAssistant` ([ADR-0023](../../adr/0023-follow-up-selected-by-code.md)) |
| 5 | 주문 작업이 `DONE` 이어도 확정 여부는 아직 모른다 → "결과 기다리는 중…" | 확정은 Saga 가 끝나야 정해진다 |
| 6 | 알림이 오면 그 주문의 **최신 알림**을 항목 옆에 표시한다 (확정됨 · 재고 부족 보류 …) | `actions.noticeFor` → `notifications.latestForOrder` |

**6단계는 실행 이후에 온 알림만 결과로 쓴다.** 항목을 실행할 때 지금까지 받은 마지막 알림 id 를 기준점(`noticeAfter`)으로 적어 두고, 그보다 뒤에 온 알림만 쓴다. 그러지 않으면 재처리 직후 예전 "보류" 알림이 결과처럼 보인다.

오류별 화면 동작은 3가지이다.

| 오류 | 화면 동작 |
|---|---|
| `ACTION_EXPIRED` | 카드를 `EXPIRED` 로 바꾸고 "시간이 지나 다시 요청해 주세요" 를 보여 준다 |
| `ACTION_ALREADY_HANDLED`, `IDEMPOTENCY_*`, `NETWORK_ERROR` | 결과를 모르는 경우이다. 서버의 최신 카드를 다시 받아 그린다 |
| 다른 탭에서 실행 중 (`EXECUTING`) | 2초마다 다시 받는다 |

> 카드 상태별 모양의 원본은 [10 7장](../../10-frontend.md)이다. 개발용 화면 `/dev/action-card` 는 `npm run dev` 에서만 열린다.

## 4. 알림 목록과 실시간 스트림

`NotificationPanel` 이 화면에 붙을 때 `notifications.start()`, 떨어질 때 `stop()` 한다. 연결은 4단계를 따른다.

```
① 목록 API 로 먼저 채운다     GET /api/notifications?afterId=0&limit=50
② 그 다음 SSE 를 연결한다     /api/notifications/stream
③ 끊기면                     [브라우저 재연결] Last-Event-ID 를 붙여 스스로 다시 연결 ─▶ 서버가 놓친 알림을 먼저 보낸다
                             [브라우저 포기]   (401, 서버 다운 등) 5초 뒤 목록 API 로 채우고 새로 연결
④ 같은 id 는 한 번만 담고, id 순으로 정렬해 최근 200개만 남긴다
```

**브라우저가 포기하면 목록 API 로 먼저 채운다.** 새 `EventSource` 는 `Last-Event-ID` 를 보내지 않기 때문이다.

> 서버 쪽 재전송은 [notification.md 3장](notification.md#3-저장에서-화면까지)에 있다.

## 5. 지켜야 할 규칙

규칙 5개이다.

| 규칙 | 이유 |
|---|---|
| 모든 호출은 `/api/**` (같은 출처) | 쿠키 인증, CORS 없음 ([ADR-0016](../../adr/0016-gateway-auth-jwt-cookie.md)) |
| 쓰기 요청에는 멱등 키 | 두 번 눌러도, 응답을 못 받고 다시 보내도 한 번만 실행된다 ([ADR-0014](../../adr/0014-idempotency-key-everywhere.md)) |
| 카드는 store 사본을 고친다 | 서버 기록(채팅 메시지)은 그대로이다. 기록을 다시 불러오면 서버 값으로 덮는다 |
| 실패 재시도는 누를 때마다 새 키 | 같은 키면 첫 재시도 응답이 그대로 돌아온다 |
| 로그아웃·세션 만료 때 store 초기화 | 남은 타이머·카드가 다음 사용자에게 보이지 않게 한다 |

## 6. 검사와 실행

**프론트는 단위 테스트가 없고, CI 에서 타입·린트·빌드를 확인한다.** 화면 동작은 [13 테스트 문서](../../13-testing.md)의 수동 체크리스트와 [시연 대본](../../demo-runbook.md)으로 확인한다.

```bash
cd frontend
npm ci
npm run lint && npm run format:check && npm run build   # CI 와 같은 검사
npm run dev                                             # :5173, /api 는 Gateway(:8080)로 프록시
```

## 7. 고칠 때 어디를 보나

하고 싶은 일 5가지이다.

| 하고 싶은 일 | 손댈 곳 |
|---|---|
| 새 화면 | `views/` + `router/index.ts` (+ 헤더 메뉴 `components/layout/AppHeader.vue`) |
| 서버 응답 필드 추가 | `api/types.ts` 먼저, 그 다음 쓰는 컴포넌트 |
| 카드 모양·버튼 | `components/action/ActionCard.vue`, `ActionItemRow.vue` |
| 카드 결과 표시 규칙 | `stores/actions.ts` 의 `noticeFor`, `ORDER_ACTIONS` |
| 알림 모양 | `components/notification/NotificationItem.vue` |

## 더 보기

[10 프론트엔드 명세](../../10-frontend.md) · [06 API 명세](../../06-api-spec.md) · [알림 서비스](notification.md) · [readModel](readmodel.md) · [주문](order.md) · [전체 안내서](../README.md)
