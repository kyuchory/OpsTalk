# 프론트엔드 (frontend)

> 운영 담당자가 쓰는 화면입니다. 채팅으로 묻고, AI 가 낸 **확인 카드**에 [예]를 누르고, 결과를 **실시간 알림**으로 받습니다. 모든 요청은 Gateway 의 `/api/**` 로 가고, 인증은 HttpOnly 쿠키(JWT)가 자동으로 실립니다.
>
> Vue 3 + TypeScript + Pinia · 개발 `npm run dev`(:5173) · 컨테이너 :3000 · 담당 이민준 · 기준 2026-12-17 develop

## 1. 한눈에

| 경로 | 화면 | 주로 쓰는 상태 |
|---|---|---|
| `/login` | 로그인 | `stores/auth.ts` |
| `/`, `/conversations/:id` | 운영 채팅 (대화 목록 · 채팅 + 카드 · 실시간 알림) | `chat`, `actions`, `notifications` |
| `/dashboard` | 재고·주문 현황, 보류 요약 (10초마다 다시 조회) | 없음 (`api/views.ts` 직접) |
| `/policies` | 정책 문서 편집 | 없음 (`api/policies.ts`) |
| `/simulator` | 시연용 주문 생성 | 없음 (`api/simulator.ts`) |

로그인하지 않았으면 라우터 가드가 `/login?redirect=원래 주소` 로 보냅니다. 쓰는 중에 세션이 끝나 401 을 받아도 같은 곳으로 갑니다(`main.ts` 의 `onUnauthorized`).

## 2. 구조

> 모든 패키지와 파일의 설명, 패키지 그림: [패키지 안내서 · frontend](../packages/frontend.md)

![화면, 상태, 통신 모듈](../../diagrams/frontend-structure.png)

경로 기준: `frontend/src/`

| 층 | 파일 | 요점 |
|---|---|---|
| 화면 | `views/ChatView.vue` | 대화 목록 · `MessageList`(말풍선 + `ActionCard`) · `NotificationPanel` |
| 상태 | [stores/chat.ts](../../../frontend/src/stores/chat.ts) | 대화 목록, 메시지, 스트리밍 중 상태. 실패한 질문은 같은 `clientMessageId` 로 다시 보냄 |
| 상태 | [stores/actions.ts](../../../frontend/src/stores/actions.ts) | actionId → 카드 사본. 확인·거절·실패 재시도, 결과 알림 연결 |
| 상태 | [stores/notifications.ts](../../../frontend/src/stores/notifications.ts) | 알림 목록(최대 200), 연결 상태, 주문별 최신 알림 |
| 통신 | [sse/chatStream.ts](../../../frontend/src/sse/chatStream.ts) | 질문 보내기: **POST 응답을 SSE 로** 받음 (`fetch-event-source`) |
| 통신 | [sse/notificationStream.ts](../../../frontend/src/sse/notificationStream.ts) | 알림: 브라우저 `EventSource` (GET, 자동 재연결) |
| 통신 | [api/http.ts](../../../frontend/src/api/http.ts) | axios. `baseURL=/api`, 서버 오류는 `ApiError` 그대로, 연결 실패는 `NETWORK_ERROR` |
| 타입 | `api/types.ts` | 서버 응답 타입 (06 API 명세와 1:1) |

**왜 SSE 가 두 종류인가:** 채팅은 질문 본문을 보내야 해서 POST 가 필요한데, 브라우저 `EventSource` 는 GET 만 됩니다. 그래서 채팅은 `fetch-event-source`, 알림은 표준 `EventSource` 를 씁니다 ([10 5·6장](../../10-frontend.md), [ADR-0022](../../adr/0022-chatmodel-streaming.md)).

## 3. 확인 카드와 결과 알림

대표 장면에서 화면이 하는 일입니다.

| # | 일어나는 일 | 코드 |
|---|---|---|
| 1 | 질문을 보내면 답이 토큰 단위로 그려지고, 도구를 쓰는 중이면 "재고 조회 중…" | `chat.send` → `sendMessage` 의 `onToken`·`onTool` |
| 2 | 답에 카드가 있으면 말풍선 아래에 카드 | `onAction` → `ActionCard` 가 `actions` 에 등록 |
| 3 | [예] → 버튼 잠금 → `POST /agent/actions/{id}/confirm` (멱등 키 `confirm:{actionId}`) | `actions.confirm` → `run` |
| 4 | 응답에 `followUp` 이 있으면 채팅에 AI 메시지와 **새 카드**를 이어 붙임 (입고 → 재처리 제안) | `ActionCard` emit → `chat.appendAssistant` ([ADR-0023](../../adr/0023-follow-up-selected-by-code.md)) |
| 5 | 주문 작업이 DONE 이어도 확정 여부는 아직 모름 → "결과 기다리는 중…" | 확정은 Saga 가 끝나야 정해짐 |
| 6 | 알림이 오면 그 주문의 **최신 알림**을 항목 옆에 표시 (확정됨 · 재고 부족 보류 …) | `actions.noticeFor` → `notifications.latestForOrder` |

**6에서 예전 알림을 결과로 착각하지 않는 법:** 항목을 실행할 때 지금까지 받은 마지막 알림 id 를 기준점(`noticeAfter`)으로 적어 둡니다. 그보다 뒤에 온 알림만 결과로 씁니다. 재처리 직후 예전 "보류" 알림이 결과처럼 보이지 않게 하기 위해서입니다.

오류 처리:

| 오류 | 화면 동작 |
|---|---|
| `ACTION_EXPIRED` | 카드를 EXPIRED 로, "시간이 지나 다시 요청해 주세요" |
| `ACTION_ALREADY_HANDLED`, `IDEMPOTENCY_*`, `NETWORK_ERROR` | 결과를 모르는 경우 → 서버의 최신 카드를 다시 받아 그림 |
| 다른 탭에서 실행 중(EXECUTING) | 2초마다 다시 받음 |

카드 상태별 모양: [10 7장](../../10-frontend.md) · 개발용 화면 `/dev/action-card`(`npm run dev` 에서만)

## 4. 알림 목록과 실시간 스트림

`NotificationPanel` 이 화면에 붙을 때 `notifications.start()`, 떨어질 때 `stop()` 합니다.

1. **먼저 목록 API 로 채움:** `GET /api/notifications?afterId=0&limit=50`
2. **그 다음 SSE 연결:** `/api/notifications/stream`
3. **끊기면:**
   - 브라우저가 `Last-Event-ID` 를 붙여 스스로 다시 연결합니다. 서버가 놓친 알림을 먼저 보내 줍니다 ([notification.md 3장](notification.md#3-저장에서-화면까지)).
   - 브라우저가 포기하면(401, 서버 다운 등) 5초 뒤 목록 API 로 놓친 것을 채우고 새로 연결합니다. 새 `EventSource` 는 `Last-Event-ID` 를 보내지 않기 때문입니다.
4. 같은 id 는 한 번만 담고, id 순으로 정렬해 최근 200개만 남깁니다.

## 5. 지켜야 할 규칙

| 규칙 | 이유 |
|---|---|
| 모든 호출은 `/api/**` (같은 출처) | 쿠키 인증, CORS 없음 ([ADR-0016](../../adr/0016-gateway-auth-jwt-cookie.md)) |
| 쓰기 요청에는 멱등 키 | 두 번 눌러도, 응답을 못 받고 다시 보내도 한 번만 실행 ([ADR-0014](../../adr/0014-idempotency-key-everywhere.md)) |
| 카드는 store 사본을 고침 | 서버 기록(채팅 메시지)은 그대로. 기록을 다시 불러오면 서버 값으로 덮음 |
| 실패 재시도는 누를 때마다 새 키 | 같은 키면 첫 재시도 응답이 그대로 돌아옴 |
| 로그아웃·세션 만료 때 store 초기화 | 남은 타이머·카드가 다음 사용자에게 보이지 않게 |

## 6. 검사와 실행

프론트는 단위 테스트가 없고 CI 에서 타입·린트·빌드를 확인합니다. 화면 동작은 [13 테스트 문서](../../13-testing.md)의 수동 체크리스트와 [시연 대본](../../demo-runbook.md)으로 확인합니다.

```bash
cd frontend
npm ci
npm run lint && npm run format:check && npm run build   # CI 와 같은 검사
npm run dev                                             # :5173, /api 는 Gateway(:8080)로 프록시
```

## 7. 고칠 때 어디를 보나

| 하고 싶은 일 | 손댈 곳 |
|---|---|
| 새 화면 | `views/` + `router/index.ts` (+ 헤더 메뉴 `components/layout/AppHeader.vue`) |
| 서버 응답 필드 추가 | `api/types.ts` 먼저, 그 다음 쓰는 컴포넌트 |
| 카드 모양·버튼 | `components/action/ActionCard.vue`, `ActionItemRow.vue` |
| 카드 결과 표시 규칙 | `stores/actions.ts` 의 `noticeFor`, `ORDER_ACTIONS` |
| 알림 모양 | `components/notification/NotificationItem.vue` |

## 더 보기

[10 프론트엔드 명세](../../10-frontend.md) · [06 API 명세](../../06-api-spec.md) · [알림 서비스](notification.md) · [readModel](readmodel.md) · [주문](order.md) · [전체 안내서](../README.md)
