# frontend 폴더

> 프론트엔드의 모든 폴더와 파일입니다. 흐름과 규칙은 [프론트엔드 안내서](../services/frontend.md)에 있습니다.
>
> 경로 기준: `frontend/src/` · 파일 44개(`.ts`·`.vue`) · 담당 사람 1·2 (화면별 분담은 [10 1장](../../10-frontend.md))

## 1. 한눈에

![frontend 폴더](../../diagrams/frontend-packages.png)

- 화면(`views`)은 조각(`components`)을 조립하고, 상태가 오래 남아야 하는 것(채팅, 확인 카드, 알림, 로그인)은 `stores`(Pinia)에 둡니다.
- 서버 호출은 모두 `api/http.ts` 를 거쳐 Gateway 의 `/api/**` 로 갑니다. 스트림(채팅 답변, 알림)만 `sse/` 에서 따로 엽니다.
- 서버와 주고받는 타입은 모두 `api/types.ts` 하나에 있습니다. [06 API 명세](../../06-api-spec.md)와 1:1 인 계약 파일이라 두 사람 모두 리뷰합니다.

| 폴더 | 의존하는 곳 (`import`) |
|---|---|
| `router` | `views`, `stores`(로그인 가드) |
| `views` | `components`, `stores`, `api`, `router`, `utils` |
| `components` | `api`(주로 `types.ts`), `stores` |
| `stores` | `api`, `sse`, `utils` |
| `sse` | `api`(타입, 401 알림) |

## 2. 진입점

| 파일 | 설명 |
|---|---|
| [`main.ts`](../../../frontend/src/main.ts) | 앱 생성, Pinia·라우터 등록. 쓰는 중에 세션이 만료되면(401) 로그인 화면으로 보내고, 로그인 후 보던 화면으로 돌아오게 함 |
| [`App.vue`](../../../frontend/src/App.vue) | `<RouterView />` 하나뿐인 최상위 틀 |
| [`env.d.ts`](../../../frontend/src/env.d.ts) | Vite 타입과 `.vue` 모듈 선언 |

## 3. `router/` — 경로와 로그인 가드

| 파일 | 설명 |
|---|---|
| [`router/index.ts`](../../../frontend/src/router/index.ts) | 경로 목록: `/login`, `/`(새 대화), `/conversations/:conversationId`, `/dashboard`, `/policies`, `/simulator`, 개발 때만 `/dev/action-card`. 로그인 안 된 상태면 `/login?redirect=` 로 보냄. `safeRedirect` 는 외부 주소로 돌아가지 않게 막음 |

## 4. `views/` — 라우트 단위 화면

| 파일 | 경로 | 설명 |
|---|---|---|
| [`ChatView.vue`](../../../frontend/src/views/ChatView.vue) | `/`, `/conversations/:id` | 운영 채팅. 왼쪽 대화 목록, 가운데 메시지·확인 카드, 오른쪽 실시간 알림. 새로고침해도 대화 복원 |
| [`DashboardView.vue`](../../../frontend/src/views/DashboardView.vue) | `/dashboard` | 현황. 탭마다 컴포넌트를 나눔(주문 탭 사람 1, 재고 탭 사람 2) |
| [`PoliciesView.vue`](../../../frontend/src/views/PoliciesView.vue) | `/policies` | 정책 문서 목록·편집. 저장하면 서버가 다시 임베딩해 AI 정책 검색에 바로 반영 |
| [`SimulatorView.vue`](../../../frontend/src/views/SimulatorView.vue) | `/simulator` | 시연용: 외부 채널 주문 N건을 간격대로 등록하고 진행 상황 표시 |
| [`LoginView.vue`](../../../frontend/src/views/LoginView.vue) | `/login` | 로그인. 세션 만료로 넘어왔으면 안내 문구 표시 |
| [`DevActionCardView.vue`](../../../frontend/src/views/DevActionCardView.vue) | `/dev/action-card` | 개발용: 확인 카드의 상태별 모양 확인. `npm run dev` 에서만 열림 |

## 5. `components/` — 화면 조각

폴더가 기능입니다. 조각은 props 로 데이터를 받고 이벤트(emit)로 알리며, 서버를 직접 부르는 것은 현황 탭과 확인 카드뿐입니다.

| 파일 | 설명 |
|---|---|
| **`action/`** | **확인 카드** ([10 7·8장](../../10-frontend.md)) |
| [`ActionCard.vue`](../../../frontend/src/components/action/ActionCard.vue) | 확인 카드 한 장. 채팅 메시지가 카드를 넘겨 주면 `stores/actions` 로 확인·거절·재시도 |
| [`ActionItemRow.vue`](../../../frontend/src/components/action/ActionItemRow.vue) | 카드 항목 한 줄. 제안 중이면 체크박스, 실행 후면 ✓/✕ + 실패 사유 + 결과 알림 |
| [`ExpiryTimer.vue`](../../../frontend/src/components/action/ExpiryTimer.vue) | 카드 남은 시간(제안 후 5분). 0 이 되면 `expired` 를 한 번 알림 |
| **`chat/`** | **채팅** |
| [`MessageList.vue`](../../../frontend/src/components/chat/MessageList.vue) | 메시지 목록. 아래로 따라 내려가되, 사용자가 위로 올려 읽는 중이면 따라가지 않음 |
| [`MessageBubble.vue`](../../../frontend/src/components/chat/MessageBubble.vue) | 메시지 한 개. 첫 글자가 오기 전엔 생각 중 표시, 카드가 있으면 `ActionCard` 를 그림, 실패면 다시 보내기 |
| [`ToolProgress.vue`](../../../frontend/src/components/chat/ToolProgress.vue) | 실행 중인 도구 표시("⟳ 재고 조회 중…"). 서버 `tool` 이벤트의 `label` 그대로 |
| [`ChatInput.vue`](../../../frontend/src/components/chat/ChatInput.vue) | 입력창. 서버 제한(2000자)을 넘지 않게 막음 |
| [`ConversationList.vue`](../../../frontend/src/components/chat/ConversationList.vue) | 대화 목록과 새 대화 버튼. 서버 시각(UTC)을 KST 로 표시 |
| **`dashboard/`** | **현황 탭** (조회 전용: 출고·취소·재처리는 채팅의 확인 카드로만) |
| [`OrderTab.vue`](../../../frontend/src/components/dashboard/OrderTab.vue) | 주문 탭(사람 1). 상태·거래처·페이지 조건을 주소(`?status=&customer=&page=`)에 두고 readModel 주문 목록 조회. 위에 품목별 보류 요약을 함께 보여 줌 |
| [`OrderTable.vue`](../../../frontend/src/components/dashboard/OrderTable.vue) | 주문 표. `loaded` 전에는 "없음" 대신 불러오는 중 |
| [`StockTab.vue`](../../../frontend/src/components/dashboard/StockTab.vue) | 재고 탭(사람 2). readModel 재고 현황, 가용 수량 기준(`below`) 필터 |
| [`StockTable.vue`](../../../frontend/src/components/dashboard/StockTable.vue) | 재고 표 |
| [`StockShortSummary.vue`](../../../frontend/src/components/dashboard/StockShortSummary.vue) | 품목별 보류 주문 요약 (주문 탭 위쪽) |
| [`orderStatus.ts`](../../../frontend/src/components/dashboard/orderStatus.ts) | 주문 상태 표시 이름. 필터와 표가 같이 씀 |
| **`notification/`** | **실시간 알림** ([10 6장](../../10-frontend.md)) |
| [`NotificationPanel.vue`](../../../frontend/src/components/notification/NotificationPanel.vue) | 채팅 화면 오른쪽 알림 목록과 연결 상태(연결 중·연결됨·재연결 중) |
| [`NotificationItem.vue`](../../../frontend/src/components/notification/NotificationItem.vue) | 알림 한 줄(레벨 색, 문구, 시각) |
| **그 밖** | |
| [`policy/PolicyList.vue`](../../../frontend/src/components/policy/PolicyList.vue) | 정책 문서 목록과 새 문서 버튼 |
| [`layout/AppHeader.vue`](../../../frontend/src/components/layout/AppHeader.vue) | 상단 바: 화면 이동 + 운영자 메뉴 |
| [`auth/OperatorMenu.vue`](../../../frontend/src/components/auth/OperatorMenu.vue) | 로그인한 운영자 이름과 로그아웃 |

## 6. `stores/` — Pinia 상태

| 파일 | 설명 |
|---|---|
| [`chat.ts`](../../../frontend/src/stores/chat.ts) | 대화 목록, 현재 대화의 메시지(서버 기록 + 스트리밍 중 상태). `send`·`retry`, 대화 열기·새 대화. 답변 스트림은 `sse/chatStream` 으로 받음 |
| [`actions.ts`](../../../frontend/src/stores/actions.ts) | 확인 카드의 화면 상태. `confirm`·`reject`·`retryFailed`·`expire`. 실행 중이면 결과가 나올 때까지 다시 조회하고, 항목별 결과 알림을 `noticeFor` 로 이어 붙임 |
| [`notifications.ts`](../../../frontend/src/stores/notifications.ts) | 실시간 알림. `start`(목록 받고 스트림 연결) → 끊기면 `catchUp` 후 5초 뒤 재연결. 화면에는 최근 200개만 남김. `latestForOrder` 는 카드가 주문 결과 알림을 찾을 때 씀 |
| [`auth.ts`](../../../frontend/src/stores/auth.ts) | 로그인한 운영자. 새로고침해도 쿠키가 살아 있으면 `/api/auth/me` 로 다시 채움 |

## 7. `sse/` — 스트림 연결

| 파일 | 설명 |
|---|---|
| [`chatStream.ts`](../../../frontend/src/sse/chatStream.ts) | 질문 보내기(`POST` 응답을 SSE 로 읽음). `token`·`tool`·`action`·`done`·`error` 이벤트를 핸들러로 넘김 |
| [`notificationStream.ts`](../../../frontend/src/sse/notificationStream.ts) | 알림 SSE 연결(`EventSource`). 쿠키는 같은 출처라 자동으로 실림 |

## 8. `api/` — HTTP 호출과 타입

| 파일 | 설명 |
|---|---|
| [`http.ts`](../../../frontend/src/api/http.ts) | 모든 호출의 공통 함수. Gateway `/api/**` 로 보내고, 에러 응답을 `ApiError` 로 바꾸며, 401 이면 `onUnauthorized` 에 등록된 처리를 부름 |
| [`types.ts`](../../../frontend/src/api/types.ts) | 서버 API 타입 전부. [06](../../06-api-spec.md)과 1:1 인 계약 파일 |
| [`agent.ts`](../../../frontend/src/api/agent.ts) | 대화·메시지 조회, 확인 카드 조회·확인·거절·실패 재시도 |
| [`views.ts`](../../../frontend/src/api/views.ts) | readModel 조회(`/agent/views/*`): 재고, 주문, 보류 요약. 원본보다 0.5~2초 늦을 수 있음 |
| [`notifications.ts`](../../../frontend/src/api/notifications.ts) | 알림 목록 |
| [`auth.ts`](../../../frontend/src/api/auth.ts) | 로그인·로그아웃·내 정보. 토큰은 HttpOnly 쿠키라 화면이 직접 다루지 않음 |
| [`policies.ts`](../../../frontend/src/api/policies.ts) | 정책 문서 목록·조회·저장·삭제 |
| [`simulator.ts`](../../../frontend/src/api/simulator.ts) | 주문 몰아 넣기 시작, 진행 상황 조회 |

## 9. `utils/`

| 파일 | 설명 |
|---|---|
| [`id.ts`](../../../frontend/src/utils/id.ts) | UUID v4. 멱등성 키와 `clientMessageId` 에 씀 |

## 더 보기

[프론트엔드 안내서](../services/frontend.md) · [패키지 안내서](README.md) · [10 프론트엔드 명세](../../10-frontend.md) · [06 API 명세](../../06-api-spec.md)
