# 10. 프론트엔드

> v0.3.2 · 모듈: `frontend` · 담당: 사람 1, 사람 2 (8장) · Vue 3 + Vite + TypeScript + Pinia + Vue Router

## 1. 화면

| 경로 | 화면 | 설명 |
|---|---|---|
| `/login` | 로그인 | 아이디·비밀번호 → 쿠키 발급 |
| `/` | 운영 채팅 (메인) | 왼쪽: 대화 목록 / 가운데: 채팅 + 확인 카드 / 오른쪽: 실시간 알림. `/` 는 새 대화 |
| `/conversations/:conversationId` | 운영 채팅 (기존 대화) | `/` 와 같은 화면. 대화 ID 가 주소에 있어 새로고침해도 그 대화로 돌아옴 (25) |
| `/dashboard` | 현황 | 요약 줄, 재고 현황 표, 주문 현황 표(상태 필터), 보류 요약 |
| `/policies` | 정책 문서 | 목록, 편집(마크다운), 저장 시 재적재 |
| `/simulator` | 시뮬레이터 | 주문 N건 생성 버튼 (시연용) |

### 메인 화면 배치

```
┌──────────────┬────────────────────────────────────────┬─────────────────────┐
│ 대화 목록     │  [사용자] A-100 50개 들어왔어            │ 실시간 알림           │
│ + 새 대화     │  [AI] 아래 내용으로 입고할까요?           │ ● 주문 1023 확정      │
│ · 12/3 입고   │  ┌──────────────────────────────┐      │ ▲ 주문 1024 보류      │
│ · 12/2 출고   │  │ 입고 확인          남은 시간 4:32 │      │ ● A-100 50개 입고     │
│              │  │ ☑ A-100 · 50개                 │      │                     │
│              │  │            [아니오]  [예]       │      │                     │
│              │  └──────────────────────────────┘      │                     │
│              │  ⟳ 재고 조회 중...                      │                     │
│              │ ┌──────────────────────────────┐ [전송]│                     │
│              │ │ 메시지 입력                      │       │                     │
└──────────────┴────────────────────────────────────────┴─────────────────────┘
```

## 2. 디렉토리

```
frontend/src/
├── main.ts
├── router/index.ts             # 인증 가드: /api/auth/me 실패 시 /login
├── api/
│   ├── http.ts                 # axios 인스턴스 (baseURL=/api, withCredentials, 에러 변환)
│   ├── auth.ts  orders.ts  stocks.ts  agent.ts  views.ts  policies.ts  simulator.ts
│   └── types.ts                # 06-api-spec 과 1:1 타입 (ActionCard 등)
├── sse/
│   ├── chatStream.ts           # POST 스트리밍 (fetch-event-source)
│   └── notificationStream.ts   # EventSource (GET, 쿠키 인증, 자동 재연결)
├── stores/
│   ├── auth.ts                 # 로그인 운영자
│   ├── chat.ts                 # 대화 목록, 현재 대화 메시지, 스트리밍 상태
│   ├── actions.ts              # actionId → 카드 상태
│   └── notifications.ts        # 알림 목록, 마지막 id
├── utils/
│   └── id.ts                   # newId(): 멱등성 키·clientMessageId. http IP 접속(비보안)에서도 동작 — crypto.randomUUID 직접 쓰지 않음
├── views/
│   ├── LoginView.vue  ChatView.vue  DashboardView.vue  PoliciesView.vue  SimulatorView.vue
└── components/
    ├── chat/ConversationList.vue  MessageList.vue  MessageBubble.vue  ChatInput.vue  ToolProgress.vue
    ├── action/ActionCard.vue  ActionItemRow.vue  ExpiryTimer.vue  ActionResult.vue
    ├── notification/NotificationPanel.vue  NotificationItem.vue
    └── dashboard/StockTable.vue  OrderTable.vue  StockShortSummary.vue
```

## 3. 공통 타입 (api/types.ts)

```ts
export type ActionType = 'ORDER' | 'RECEIVE' | 'RETRY' | 'SHIP' | 'CANCEL';
export type ActionStatus = 'PROPOSED' | 'EXECUTING' | 'DONE' | 'PARTIAL' | 'FAILED' | 'REJECTED' | 'EXPIRED';
export type ItemStatus = 'WAITING' | 'DONE' | 'FAILED' | 'SKIPPED';

export interface ActionItem {
  itemNo: number;
  displayText: string;          // "OO상사 · 주문 1023 · A-100 30개"
  warning: string | null;       // "가용 3개 → 보류될 수 있음"
  selected: boolean;
  status: ItemStatus;
  resultRef?: string;
  errorCode?: string;
  errorMessage?: string;
}

export interface ActionCard {
  actionId: string;
  actionType: ActionType;
  preview: string;              // 카드 제목
  status: ActionStatus;
  expiresAt: string;            // ISO UTC
  items: ActionItem[];
  basis: { source: string; section: string }[];   // RAG 근거
}

export interface ApiError { code: string; message: string; traceId: string; details?: unknown }
```

## 4. HTTP 클라이언트

```ts
// api/http.ts
import axios from 'axios';

export const http = axios.create({
  baseURL: '/api',              // Vite 프록시 → Gateway :8080
  withCredentials: true,        // ACCESS_TOKEN 쿠키 전송
  timeout: 10_000,
});

// 서버 에러를 ApiError 로 통일, 401이면 등록된 처리(main.ts: 로그인 화면으로)
http.interceptors.response.use(
  (res) => res,
  (err) => {
    if (err.response?.status === 401 && !['/auth/login', '/auth/me'].includes(err.config?.url)) unauthorizedHandler?.();
    return Promise.reject(toApiError(err));   // 서버 ApiError 그대로, 연결 실패는 NETWORK_ERROR
  },
);
```

### 4.1 인증 (19에서 결정)

- **로그인 상태**: `stores/auth.ts` 의 `operator`. 토큰은 HttpOnly 쿠키라 화면이 읽지 못하므로, 새로고침하면 `GET /api/auth/me` 로 다시 확인합니다(`ensureLoaded()`, 여러 번 불러도 요청 1번).
- **가드** (`router/index.ts`): `meta.public` 이 아닌 화면은 `ensureLoaded()` 가 null 이면 `/login?redirect=원래 주소`. 로그인한 채 `/login` 에 오면 redirect(없으면 `/`)로. redirect 는 `/` 로 시작하는 같은 사이트 경로만 받음(`//`, `/\` 로 시작하면 `/`).
- **쓰는 중 401**(세션 만료): `http.ts` 가 `onUnauthorized` 로 등록된 처리(main.ts)를 부름 → 상태 비우고 `/login?redirect=현재 화면`. http.ts 가 router 를 직접 import 하면 router → store → api → http 순환이라 등록 방식. 로그인 실패(`/auth/login`)·로그인 확인(`/auth/me`)의 401 은 화면이 직접 처리.
- **로그아웃**: `components/auth/OperatorMenu.vue`(이름 + 로그아웃 버튼) — 08 레이아웃 상단 바에 놓음. 서버 호출이 실패해도 화면 상태는 비우고 로그인 화면으로.
- **없는 주소**는 `/` 로 보냄(로그인 후 빈 화면 방지). 08 에서 `/dashboard` 등 라우트를 추가하면 그 주소는 그대로 동작.

```ts
// api/agent.ts — 확인 API: 멱등성 키를 카드 단위로 고정 (더블클릭해도 같은 키)
export const confirmAction = (actionId: string, selectedItemNos: number[]) =>
  http.post(`/agent/actions/${actionId}/confirm`, { selectedItemNos }, {
    headers: { 'Idempotency-Key': `confirm:${actionId}` },
  });

export const rejectAction = (actionId: string) =>
  http.post(`/agent/actions/${actionId}/reject`, null, {
    headers: { 'Idempotency-Key': `reject:${actionId}` },
  });
```

```ts
// vite.config.ts
export default defineConfig({
  plugins: [vue()],
  server: {
    proxy: { '/api': { target: 'http://localhost:8080', changeOrigin: true } },  // 쿠키가 같은 출처로 동작
  },
});
```

## 5. 채팅 스트리밍 (POST + SSE)

브라우저 기본 `EventSource`는 GET만 되므로, 질문 전송은 `@microsoft/fetch-event-source`를 씁니다.

```ts
// sse/chatStream.ts
import { fetchEventSource } from '@microsoft/fetch-event-source';
import type { ActionCard } from '@/api/types';

export interface ChatHandlers {
  onToken(text: string): void;
  onTool(e: { name: string; phase: 'start' | 'end'; label?: string }): void;
  onAction(card: ActionCard): void;
  onDone(messageId: number): void;
  onError(code: string, message: string): void;
}

export async function sendMessage(conversationId: string, text: string, h: ChatHandlers) {
  const clientMessageId = crypto.randomUUID();                 // 재전송 방지용 ID
  await fetchEventSource(`/api/agent/conversations/${conversationId}/messages`, {
    method: 'POST',
    credentials: 'include',                                    // 쿠키 인증
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ text, clientMessageId }),
    openWhenHidden: true,                                      // 탭이 가려져도 끊지 않음
    onmessage(ev) {                                            // 서버의 event 이름별 분기
      const data = JSON.parse(ev.data);
      switch (ev.event) {
        case 'token':  h.onToken(data.text); break;
        case 'tool':   h.onTool(data); break;
        case 'action': h.onAction(data); break;
        case 'done':   h.onDone(data.messageId); break;
        case 'error':  h.onError(data.code, data.message); break;
      }
    },
    onerror(err) { h.onError('NETWORK_ERROR', String(err)); throw err; },  // throw → 자동 재시도 막음
  });
}
```

### 5.1 채팅 화면 구현 메모 (25에서 결정)

- **위 코드와 다른 점** (`sse/chatStream.ts`)
  - 스트림을 열기 전 JSON 에러(400·404·409)는 `onopen` 에서 응답 본문을 읽어 `onError` 로 넘김. 401 이면 `http.ts` 의 `notifyUnauthorized()` 로 로그인 화면(4.1과 같은 처리).
  - `done`·`error` 없이 연결이 끝나면 `NETWORK_ERROR`("답변을 받는 중에 연결이 끊겼습니다"). 끊겨도 **다시 연결하지 않음**(같은 질문이 두 번 처리되지 않게).
  - `signal` 로 중단 가능. 중단하면 아무 handler 도 부르지 않음.
- **새 대화**: [+ 새 대화] 는 화면만 비우고, 서버 대화(`POST /agent/conversations`)는 **첫 질문을 보낼 때** 만듦(빈 대화가 목록에 쌓이지 않게). 만들어지면 주소를 `/conversations/{id}` 로 바꿈.
- **다시 보내기**: `LLM_UNAVAILABLE`·`NETWORK_ERROR` 면 질문 말풍선 아래 [다시 보내기] → **같은 `clientMessageId`** 로 다시 보냄. 서버가 이미 받은 질문이면 409 `IDEMPOTENCY_IN_PROGRESS` → 대화 기록을 다시 불러와 그림.
- **다른 대화로 옮기면** 받던 스트림을 끊음. 서버는 답변을 끝까지 받아 저장하므로(08 8.1) 다시 열면 보임. 늦게 온 기록 응답이 지금 대화를 덮지 않게 순번으로 막음.
- **도구 진행 표시**: `tool` start 의 `label` 을 말풍선 안에 "⟳ 재고 조회 중…" 으로, end 에서 지움. 첫 글자 전에는 점 세 개(생각 중).
- **입력**: Enter 보내기, Shift+Enter 줄바꿈. **한글 조합 중 Enter 는 무시**(`isComposing`), 안 그러면 마지막 글자가 한 번 더 전송됨. 최대 2000자(06 6장), 답변 중에는 잠금.
- **답변 글자**는 마크다운 없이 줄바꿈만 살려 표시(`white-space: pre-wrap`). 마크다운 표시는 AI 답변 다듬기 때 함께 결정.
- **확인 카드**: `components/chat/MessageBubble.vue` 가 `ActionCard`(사람 1, 23)를 그림. 후속 제안을 붙이는 함수는 `useChatStore().appendAssistant(text, card)`.
- **로그아웃·세션 만료** 때 채팅 상태도 비움(`useChatStore().reset()`). 다음 운영자에게 이전 대화가 보이지 않게.
- 3단 레이아웃(오른쪽 실시간 알림)은 08·18 에서 붙임. 지금은 `ChatView` 가 상단 바(`OperatorMenu`) + 대화 목록 + 채팅 2단.

### 5.2 현황(재고)·정책 문서 화면 메모 (29에서 결정)

- **주소**: `/dashboard`(재고 탭, `?tab=orders` 는 주문 탭, 5.4), `/policies?doc={docId}`. 고른 탭·문서가 주소에 있어 새로고침해도 유지.
- **요약 줄** (`components/dashboard/DashboardSummary.vue`, `fe/design-layout`): 탭 위에 가용 0 품목, 가용 10개 미만, 재고 부족 보류 주문(건·수량), 전체 품목. `DashboardView` 가 `GET /agent/views/stocks`·`stock-short-summary` 를 10초마다(화면이 보일 때만) 조회. 누르면 해당 탭으로. 기준(10개)은 재고 표 색과 같은 `stockLevel.ts`.
- **재고 탭** (`components/dashboard/StockTab.vue` + `StockTable.vue`): `GET /agent/views/stocks`, "가용 N개 미만만" 필터, 10초마다 자동 갱신(탭이 보일 때만). 가용 0 이하 빨강, 10 미만 노랑.
- **정책 문서** (`views/PoliciesView.vue`, `components/policy/PolicyList.vue`): 목록·편집·새 문서·삭제. 저장(`PUT`)마다 새 `Idempotency-Key`(UUID), 버튼은 저장 중 잠금. 저장 결과의 조각 수를 안내. 503 `LLM_UNAVAILABLE` 이면 "기존 문서는 그대로" 안내. 입력 검증은 서버와 같게(docId 소문자·숫자·하이픈 1~50자, 제목 200자, 본문 2만 자).
- **저장 안 한 내용**: 다른 문서·화면으로 옮기거나 새로고침하면 확인을 물음.
- **상단 바** `components/layout/AppHeader.vue`: 화면 이동(채팅·현황·정책 문서) + `OperatorMenu`. 08 레이아웃이 들어오면 그쪽으로 옮김.

### 5.3 시뮬레이터 화면 메모 (30에서 결정)

- `/simulator` (`views/SimulatorView.vue`): 주문 수·간격(ms)·품목(재고 현황에서 체크 + 직접 입력, 없는 코드면 UNKNOWN_SKU 보류). 검증은 서버와 같게(06 7장). 예상 소요 시간 표시.
- 보낸 기록은 이 화면을 연 뒤의 것만(화면 상태). 끝날 때까지 0.5초마다 `GET /simulator/bursts/{id}` → 성공·실패 진행 막대. 시뮬레이터가 재시작돼 기록이 사라지면 "확인 불가".

### 5.4 현황(주문) 화면 메모 (27에서 결정)

- **주문 탭** (`components/dashboard/OrderTab.vue` + `OrderTable.vue`, `StockShortSummary.vue`): 위에 품목별 보류 요약(`GET /agent/views/stock-short-summary`), 아래에 주문 표(`GET /agent/views/orders`, 최근 접수 순, 20건씩). 보류 요약은 필터와 관계없이 항상 전체.
- **조건은 주소가 원본**: `?tab=orders&status=&customer=&page=`(page 는 1부터, API 는 0부터). 새로고침·뒤로 가기에도 유지. 조건을 바꾸면 1페이지로. 잘못된 status·page 는 무시하고, 마지막 페이지를 넘으면 마지막 페이지로.
- **갱신**: 10초마다(탭이 보일 때만). 실패하면 받아 둔 표는 두고 오류만 표시. 두 API 는 따로 처리해 하나가 실패해도 나머지는 보임. 늦게 온 이전 조건의 응답은 순번으로 버림.
- **상태 이름** (`components/dashboard/orderStatus.ts`): 처리 중·확정·보류·출고 완료·취소·시간 초과. 보류는 사유(재고 부족·없는 품목)도 표시.
- **조회 전용**: 출고·취소·재처리 버튼은 두지 않음. 작업은 채팅의 확인 카드로만.

## 6. 알림 스트림 (GET SSE)

```ts
// sse/notificationStream.ts
export function connectNotifications(onNotify: (n: Notification) => void): () => void {
  // 쿠키가 자동으로 실림 (같은 출처). 끊기면 브라우저가 Last-Event-ID 를 붙여 자동 재연결
  const es = new EventSource('/api/notifications/stream', { withCredentials: true });
  es.addEventListener('notification', (ev) => onNotify(JSON.parse((ev as MessageEvent).data)));
  es.onerror = () => { /* 브라우저가 자동 재연결. 상태 표시만 */ };
  return () => es.close();                                     // 로그아웃·화면 이탈 시 호출
}
```

- 로그인 직후 `GET /api/notifications?afterId=0&limit=50`으로 최근 알림을 채우고, 그다음 스트림을 연결합니다.
- 알림에 `orderId`가 있으면, 같은 주문을 가진 확인 카드 항목 옆에 결과(확정/보류)를 표시합니다. 예: 재처리 카드의 "주문 1023 · 확정됨 ✓"
- 구현 메모 (18): 연결 상태는 `연결 중 → 실시간 ↔ 재연결 중`으로 표시합니다. 브라우저 `EventSource`는 200 이 아닌 응답(401, 서버 다운)을 받으면 재연결을 포기하므로, 그때는 5초 뒤 목록 API 로 놓친 알림을 먼저 채우고(세션 만료면 여기서 401 → 로그인 화면) 새로 연결합니다. 새 `EventSource`는 `Last-Event-ID`를 보내지 않기 때문입니다. 화면에는 최근 200개까지만 둡니다.

## 7. 확인 카드 동작

| 카드 상태 | 표시 | 버튼 |
|---|---|---|
| PROPOSED | 항목 체크박스, 경고, 근거 문서, 남은 시간 | [아니오] [예] (체크 0개면 [예] 비활성) |
| EXECUTING | 스피너 | 없음 |
| DONE | 항목별 ✓ | 없음 |
| PARTIAL / FAILED | 항목별 ✓ / ✕ + 실패 사유 | [실패 항목 다시 시도] |
| REJECTED / EXPIRED | 회색 처리 | 없음 |

- [예]를 누르면 즉시 버튼을 비활성화합니다(서버 낙관적 락·멱등성 키와 별개로 UI에서도 막음).
- 응답에 `followUp`이 있으면 채팅에 AI 메시지와 새 카드를 이어 붙입니다.
- 409 `ACTION_EXPIRED` → "시간이 지나 다시 요청해 주세요" 표시, 카드 EXPIRED 처리.

### 7.1 확인 카드 구현 메모 (23에서 결정)

- **파일**: `components/action/ActionCard.vue`(카드), `ActionItemRow.vue`(항목 한 줄), `ExpiryTimer.vue`(남은 시간), `stores/actions.ts`(actionId → 카드 상태), API 는 `api/agent.ts`.
- **카드 상태는 store 의 사본**: 채팅 메시지의 카드(서버 기록)는 고치지 않음. 채팅이 기록을 다시 불러와 **새 카드 객체**를 넘길 때만 서버 값으로 덮고, 같은 객체로 다시 그려질 때는 확인 결과를 유지.
- **멱등성 키**: 확인 `confirm:{actionId}`, 거절 `reject:{actionId}`(07 7.1). 실패 재시도는 여러 번 할 수 있어 **누를 때마다 새 키** `retry-failed:{actionId}:{UUID}` — 같은 키면 첫 재시도 응답이 그대로 돌아오기 때문.
- **버튼 잠금**: 요청 중에는 카드 버튼 전부 잠금. 체크 0개면 [예] 비활성.
- **오류**: `ACTION_EXPIRED` → 카드 EXPIRED + 안내. `ACTION_ALREADY_HANDLED`(다른 탭이 처리), `IDEMPOTENCY_*`, `NETWORK_ERROR`(결과를 모름) → 서버 `message` 표시 후 `GET /agent/actions/{id}` 로 최신 카드를 다시 그림. 그 밖은 `message` 만.
- **남은 시간**: 0 이 되면 화면에서 EXPIRED 로 바꿈(서버도 확인 시점에 409, 1분 안에 스케줄러가 EXPIRED). 1분 아래는 빨강.
- **EXECUTING 으로 받은 카드**(다른 탭에서 실행 중, 새로고침): 끝날 때까지 2초마다 다시 받음. 없는 카드·남의 카드(404·403)면 그만.
- **알림 결과**: 주문 작업(ORDER·RETRY·SHIP·CANCEL)의 DONE 항목은 `resultRef`(주문 ID)의 가장 최근 알림을 옆에 표시(확정됨·재고 부족 보류·출고 완료·취소됨·재처리 중). **그 항목을 실행한 뒤에 온 알림만** 씀 — 재처리 직후 예전 "보류" 알림이 결과처럼 보이지 않게. 기준점은 항목마다 둠(실패 재시도는 실패 항목만 다시 실행하므로 성공 항목의 "확정됨"은 유지). 기록에서 복원한 카드는 받은 알림 중 최근 것. ORDER·RETRY 는 알림 전까지 "결과 기다리는 중…".
- **`followUp`** (26): 확인·실패 재시도 응답에 `followUp` 이 있으면 `ActionCard` 가 `followUp` 을 emit → `MessageBubble` 이 `chat.appendAssistant(message, card)`. 같은 대화를 다시 열면 서버 기록에 같은 안내·카드가 있음.
- **로그아웃·세션 만료** 때 `useActionsStore().reset()` (다시 받기 타이머 정리).
- **개발용 화면** `/dev/action-card`: `npm run dev` 에서만 등록, 로그인 없이 상태별 목 카드. 버튼은 실제 API 를 부름.

## 8. 담당과 개발 순서 (2인 분담)

프론트는 기능을 만든 사람이 그 화면까지 만듭니다. ([12](12-branch-plan.md))

| 주 | 브랜치 | 담당 | 결과물 | 백엔드 의존 |
|---|---|---|---|---|
| 1 | `chore/03-contracts` | 같이 | `api/types.ts` (06 문서와 1:1) | 없음 |
| 2 | `fe/08-fe-init` | 사람 1 | Vite 프로젝트, 3단 레이아웃, 라우트, http.ts, `/dev/action-card` | 없음 |
| 4 | `fe/18-fe-notifications` | 사람 1 | 알림 패널, 최초 로드 + SSE | 17 알림 |
| 4 | `fe/19-fe-login` | 사람 2 | 로그인, 인증 가드, 로그아웃 | 14 Gateway |
| 5 | `fe/23-fe-action-card` | 사람 1 | 확인 카드 컴포넌트, 확인·거절·재시도, 알림 결과 연결 | 22 확인 API |
| 5 | `fe/25-fe-chat` | 사람 2 | 대화 목록, 스트리밍 채팅, 도구 진행 표시, 카드 렌더 | 20·21 채팅 |
| 6 | `feat/26-agent-followup` (화면 포함) | 사람 1 | followUp을 채팅에 이어 붙이기 | 22 |
| 6 | `fe/27-fe-order-dashboard` | 사람 1 | 주문 현황, 보류 요약 | 21 views |
| 6 | `fe/29-fe-stock-policies` | 사람 2 | 재고 현황, 정책 문서 편집 | 21, 24 |
| 6 | `feat/30-simulator` (화면 포함) | 사람 2 | 시뮬레이터 화면 | 30 |

| 디렉토리 | 담당 |
|---|---|
| `components/layout`, `components/notification`, `components/action`, `stores/notifications`, `stores/actions`, `sse/notificationStream.ts` | 사람 1 |
| `views/LoginView`, `components/chat`, `stores/chat`, `stores/auth`, `sse/chatStream.ts`, `views/PoliciesView`, `views/SimulatorView` | 사람 2 |
| `views/DashboardView` | 주문 탭 사람 1 · 재고 탭 사람 2 (탭 컴포넌트를 따로 만들어 파일 충돌 방지) |
| `api/types.ts` | 공동 (계약, 수정 시 상대 리뷰) |

### 컴포넌트 경계

채팅 화면(사람 2)이 확인 카드(사람 1)를 가져다 씁니다.

```ts
// components/action/ActionCard.vue 의 계약
defineProps<{ card: ActionCard }>();                                   // 06 문서 확인 카드 JSON
defineEmits<{ followUp: [message: string, card: ActionCard] }>();      // 후속 제안 → 채팅에 붙임
```

```vue
<!-- components/chat/MessageBubble.vue (사람 2) -->
<ActionCard v-if="message.action" :card="message.action"
            @follow-up="(msg, card) => chat.appendAssistant(msg, card)" />
```

카드 컴포넌트가 아직 없으면 `<pre>{{ message.action }}</pre>`로 대신하고, 머지 후 교체합니다. API 없이 화면을 만들 때는 `VITE_USE_MOCK=true`로 목 응답을 씁니다. 타입(`types.ts`)은 [06](06-api-spec.md)과 항상 같게 유지합니다.
