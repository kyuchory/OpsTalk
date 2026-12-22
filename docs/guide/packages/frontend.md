# frontend 폴더

> 프론트엔드의 폴더 7개와 파일 49개가 각각 무슨 일을 하는지 정리한 문서이다. 파일을 열었을 때 찾아보는 사전 역할을 하며, 흐름과 규칙은 [프론트엔드 안내서](../services/frontend.md)가 맡는다.
>
> 경로 기준: `frontend/src/` · 파일 49개(`.ts`·`.vue`) · 담당 사람 1·2 (화면별 분담의 원본은 [10 1장](../../10-frontend.md)이다)

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 서버는 어디서 부르는가? | 모든 HTTP 호출은 `api/http.ts` 를 거쳐 Gateway 의 `/api/**` 로 간다. 스트림 두 개만 `sse/` 에서 연다 | 7장, 6장 |
| 오래 남아야 하는 상태는 어디 있는가? | `stores/` 의 Pinia store 4개(채팅, 확인 카드, 알림, 로그인)에 있다 | 5장 |
| 서버와 주고받는 타입은 어디 있는가? | `api/types.ts` 한 파일에 모두 있다 | 7장 |
| 이 화면은 누가 맡는가? | 현황의 주문 탭은 사람 1, 재고 탭은 사람 2 이다. 나머지는 10 1장을 따른다 | 3장 |

### 핵심 규칙

이 폴더의 파일은 아래 규칙 네 가지를 지킨다.

**1. 서버 호출은 `api/http.ts` 한 곳을 거친다.**

`http.ts` 가 Gateway 주소(`/api`)를 붙이고, 에러 응답을 `ApiError` 로 바꾸고, 401 이면 로그인 화면으로 보낸다. 다른 곳에서 직접 `fetch` 하면 이 세 가지를 따로 구현해야 하고, 세션이 만료돼도 화면이 알아채지 못한다. <!-- 확인 필요: 추론으로 추가 -->

**2. 서버와 주고받는 타입은 `api/types.ts` 에만 둔다.**

[06 API 명세](../../06-api-spec.md)와 1:1 인 계약 파일이라 두 사람 모두 리뷰한다. 화면마다 타입을 따로 만들면 서버 응답이 바뀌었을 때 고칠 곳을 놓친다. <!-- 확인 필요: 추론으로 추가 -->

**3. 현황 화면은 조회만 한다.**

출고·취소·재처리 같은 쓰기는 채팅의 확인 카드로만 한다. 현황 탭에는 쓰기 버튼이 없다.

**4. 색·글자 크기·둥글기·간격은 `styles/tokens.css` 변수로 쓴다.**

컴포넌트에 hex 를 직접 쓰지 않는다. 글자 색은 흰 배경과 페이지 배경에서 대비 4.5:1 이상으로 정해 두었고, 색을 바꿀 때 한 곳만 고친다 ([14](../../14-code-convention.md) 10장).

### 전체 그림

![frontend 폴더](../../diagrams/frontend-packages.png)

의존은 한 방향으로 흐른다.

```
router ─▶ views ─▶ components ─▶ stores ─▶ sse ─▶ api
                 (views·components 도 api 를 직접 쓴다. 주로 types.ts)
```

| 폴더 | 하는 일 | 하지 않는 일 | 의존하는 곳 (`import`) |
|---|---|---|---|
| `router` | 경로 목록, 로그인 가드 | 화면 그리기 | `views`, `stores`(로그인 가드) |
| `views` | 라우트 하나에 화면 하나를 조립한다 | 공통 조각 만들기 | `components`, `stores`, `api`, `router`, `utils` |
| `components` | 화면 조각. props 로 받고 emit 으로 알린다 | 서버 호출 (현황 탭 2개만 예외) | `api`(주로 `types.ts`), `stores` |
| `stores` | 화면을 넘어 남아야 하는 상태 | 화면 그리기 | `api`, `sse`, `utils` |
| `sse` | 채팅·알림 스트림 연결 | 상태 보관 | `api`(타입, 401 알림) |
| `api` | HTTP 호출과 타입 | 상태 보관 | — |
| `utils` | 도구 함수 | — | — |

> 진입점은 `main.ts`(앱 생성, 401 처리 등록)와 `App.vue`(최상위 틀) 두 개이다 (1장).

## 1. 진입점

파일 3개와 전역 스타일 2개이다.

| 파일 | 하는 일 |
|---|---|
| [`main.ts`](../../../frontend/src/main.ts) | 앱을 만들고 Pinia·라우터를 등록한다. 쓰는 중에 세션이 만료되면(401) 로그인 화면으로 보내고, 로그인 후 보던 화면으로 돌아오게 한다 |
| [`App.vue`](../../../frontend/src/App.vue) | `<RouterView />` 하나뿐인 최상위 틀 |
| [`env.d.ts`](../../../frontend/src/env.d.ts) | Vite 타입과 `.vue` 모듈 선언 |
| [`styles/tokens.css`](../../../frontend/src/styles/tokens.css) | 디자인 토큰: 글꼴, 글자 크기 6단계, 간격(4px 단위), 둥글기, 색(바탕·선·글자·메인·성공·경고·위험) |
| [`styles/base.css`](../../../frontend/src/styles/base.css) | 전역 기본값: 글꼴·글자 색·배경, 키보드 포커스 테두리(`:focus-visible`), 움직임 줄이기 설정, 체크박스 18px, 누름 표시, `.sr-only`(스크린리더 전용 글자) |

## 2. `router/` — 경로와 로그인 가드

파일 1개이다. [`router/index.ts`](../../../frontend/src/router/index.ts) 가 경로 7개와 로그인 가드를 둔다.

| 경로 | 화면 | 비고 |
|---|---|---|
| `/login` | `LoginView` | 로그인 없이 열린다 |
| `/` | `ChatView` | 새 대화 |
| `/conversations/:conversationId` | `ChatView` | 기존 대화 |
| `/dashboard` | `DashboardView` | |
| `/policies` | `PoliciesView` | |
| `/simulator` | `SimulatorView` | |
| `/dev/action-card` | `DevActionCardView` | 개발 때만 |

**로그인이 안 된 상태면 `/login?redirect=원래 주소` 로 보낸다.** 로그인 뒤 돌아갈 때는 `safeRedirect` 가 외부 주소로 가지 않게 막는다. 없는 경로는 `/` 로 보낸다.

## 3. `views/` — 라우트 단위 화면

파일 6개이다.

| 파일 | 경로 | 하는 일 |
|---|---|---|
| [`ChatView.vue`](../../../frontend/src/views/ChatView.vue) | `/`, `/conversations/:id` | 운영 채팅. 왼쪽 대화 목록, 가운데 메시지·확인 카드, 오른쪽 실시간 알림. 새로고침해도 대화를 복원한다 |
| [`DashboardView.vue`](../../../frontend/src/views/DashboardView.vue) | `/dashboard` | 현황. 맨 위 요약 줄(재고·보류 요약을 10초마다 조회), 그 아래 탭마다 컴포넌트를 나눈다 (주문 탭 사람 1, 재고 탭 사람 2) |
| [`PoliciesView.vue`](../../../frontend/src/views/PoliciesView.vue) | `/policies` | 정책 문서 목록·편집. 저장하면 서버가 다시 임베딩해 AI 정책 검색에 바로 반영된다 |
| [`SimulatorView.vue`](../../../frontend/src/views/SimulatorView.vue) | `/simulator` | 시연용. 외부 채널 주문 N건을 간격대로 등록하고 진행 상황을 보여 준다 |
| [`LoginView.vue`](../../../frontend/src/views/LoginView.vue) | `/login` | 로그인. 세션 만료로 넘어왔으면 안내 문구를 보여 준다 |
| [`DevActionCardView.vue`](../../../frontend/src/views/DevActionCardView.vue) | `/dev/action-card` | 개발용. 확인 카드의 상태별 모양을 확인한다. `npm run dev` 에서만 열린다 |

> 탭을 컴포넌트로 나눈 것은 두 사람이 같은 파일을 고쳐 충돌하지 않게 하기 위해서이다.

## 4. `components/` — 화면 조각

파일 23개이다. 폴더가 곧 기능이며, 기능 7개와 공통(`common/`)으로 나뉜다.

**서버를 직접 부르는 컴포넌트는 현황 탭 두 개(`OrderTab`, `StockTab`)뿐이다.** 나머지는 props 로 데이터를 받거나 store 를 거친다.

### 4.1 `action/` — 확인 카드 (3)

| 파일 | 하는 일 |
|---|---|
| [`ActionCard.vue`](../../../frontend/src/components/action/ActionCard.vue) | 확인 카드 한 장. 채팅 메시지가 카드를 넘겨 주면 `stores/actions` 로 확인·거절·재시도한다 |
| [`ActionItemRow.vue`](../../../frontend/src/components/action/ActionItemRow.vue) | 카드 항목 한 줄. 제안 중이면 체크박스, 실행 뒤에는 ✓/✕ 와 실패 사유, 결과 알림을 보여 준다 |
| [`ExpiryTimer.vue`](../../../frontend/src/components/action/ExpiryTimer.vue) | 카드 남은 시간 (제안 후 5분). 0 이 되면 `expired` 를 한 번 알린다 |

> 카드 모양과 컴포넌트 계약의 원본은 [10 7·8장](../../10-frontend.md)이다.

### 4.2 `chat/` — 채팅 (5)

| 파일 | 하는 일 |
|---|---|
| [`MessageList.vue`](../../../frontend/src/components/chat/MessageList.vue) | 메시지 목록. 새 메시지를 따라 내려가지만, 사용자가 위로 올려 읽는 중이면 따라가지 않는다 |
| [`MessageBubble.vue`](../../../frontend/src/components/chat/MessageBubble.vue) | 메시지 한 개. 첫 글자가 오기 전에는 생각 중 표시, 카드가 있으면 `ActionCard`, 실패면 다시 보내기 버튼을 그린다 |
| [`ToolProgress.vue`](../../../frontend/src/components/chat/ToolProgress.vue) | 실행 중인 도구 표시 ("⟳ 재고 조회 중…"). 서버 `tool` 이벤트의 `label` 을 그대로 쓴다 |
| [`ChatInput.vue`](../../../frontend/src/components/chat/ChatInput.vue) | 입력창. 서버 제한(2000자)을 넘지 않게 막는다 |
| [`ConversationList.vue`](../../../frontend/src/components/chat/ConversationList.vue) | 대화 목록과 새 대화 버튼. 서버 시각(UTC)을 KST 로 보여 준다 |

### 4.3 `dashboard/` — 현황 탭 (8)

| 파일 | 담당 | 하는 일 |
|---|---|---|
| [`OrderTab.vue`](../../../frontend/src/components/dashboard/OrderTab.vue) | 사람 1 | 주문 탭. readModel 주문 목록을 조회하고, 위에 품목별 보류 요약을 함께 보여 준다 |
| [`OrderTable.vue`](../../../frontend/src/components/dashboard/OrderTable.vue) | 사람 1 | 주문 표 |
| [`StockShortSummary.vue`](../../../frontend/src/components/dashboard/StockShortSummary.vue) | 사람 1 | 품목별 보류 주문 요약 (주문 탭 위쪽) |
| [`orderStatus.ts`](../../../frontend/src/components/dashboard/orderStatus.ts) | 사람 1 | 주문 상태 표시 이름. 필터와 표가 같이 쓴다 |
| [`DashboardSummary.vue`](../../../frontend/src/components/dashboard/DashboardSummary.vue) | 사람 1 | 현황 맨 위 요약 줄: 가용 0 품목, 가용 10개 미만, 재고 부족 보류 주문, 전체 품목. 누르면 해당 탭으로 |
| [`stockLevel.ts`](../../../frontend/src/components/dashboard/stockLevel.ts) | 사람 1 | 가용 수준(0 이하 빨강, 10 미만 노랑). 재고 표와 요약 줄이 같이 쓴다 |
| [`StockTab.vue`](../../../frontend/src/components/dashboard/StockTab.vue) | 사람 2 | 재고 탭. readModel 재고 현황을 가용 수량 기준(`below`)으로 거른다 |
| [`StockTable.vue`](../../../frontend/src/components/dashboard/StockTable.vue) | 사람 2 | 재고 표 |

**주문 탭의 조건은 주소(`?status=&customer=&page=`)에 둔다.** 그래서 새로고침이나 뒤로 가기에도 조건이 유지된다.

**표는 `loaded` 전에 "없음" 대신 불러오는 중을 보여 준다.** 데이터를 받기 전과 받았는데 비어 있는 경우를 구분하기 위해서이다.

### 4.4 `notification/` — 실시간 알림 (2)

| 파일 | 하는 일 |
|---|---|
| [`NotificationPanel.vue`](../../../frontend/src/components/notification/NotificationPanel.vue) | 채팅 화면 오른쪽의 알림 목록과 연결 상태 (연결 중·연결됨·재연결 중) |
| [`NotificationItem.vue`](../../../frontend/src/components/notification/NotificationItem.vue) | 알림 한 줄 (레벨 색, 문구, 시각) |

> 알림 화면의 원본은 [10 6장](../../10-frontend.md)이다.

### 4.5 그 밖 (5)

| 파일 | 하는 일 |
|---|---|
| [`policy/PolicyList.vue`](../../../frontend/src/components/policy/PolicyList.vue) | 정책 문서 목록과 새 문서 버튼 |
| [`layout/AppHeader.vue`](../../../frontend/src/components/layout/AppHeader.vue) | 상단 바. 화면 이동과 운영자 메뉴, 키보드용 "본문으로 건너뛰기" 링크(`#main`) |
| [`auth/OperatorMenu.vue`](../../../frontend/src/components/auth/OperatorMenu.vue) | 로그인한 운영자 이름과 로그아웃 |
| [`common/AppIcon.vue`](../../../frontend/src/components/common/AppIcon.vue) | 작은 SVG 아이콘(확인·실패·제외·경고·점). 글자 색과 크기를 따른다 |
| [`common/StatusNote.vue`](../../../frontend/src/components/common/StatusNote.vue) | 상태 표시 한 줄: 오류(빨간 바탕·경고 아이콘·`role=alert`), 불러오는 중(회전 표시), 빈 목록. 모든 화면이 같은 모양을 쓴다 |

## 5. `stores/` — Pinia 상태

파일 4개이다.

| 파일 | 담는 상태 | 주요 동작 |
|---|---|---|
| [`chat.ts`](../../../frontend/src/stores/chat.ts) | 대화 목록, 현재 대화의 메시지 (서버 기록 + 스트리밍 중 상태) | `send`·`retry`, 대화 열기·새 대화. 답변 스트림은 `sse/chatStream` 으로 받고, 글자는 `utils/smoothText` 로 고르게 붙인다. 답변이 끝나도 메시지 `key` 는 바꾸지 않는다(바꾸면 말풍선·카드가 다시 그려져 깜빡임) |
| [`actions.ts`](../../../frontend/src/stores/actions.ts) | 확인 카드의 화면 상태 | `confirm`·`reject`·`retryFailed`·`expire`. 실행 중이면 결과가 나올 때까지 다시 조회한다. 실행 5초·15초 뒤 결과 알림이 덜 온 항목이 있으면 알림 목록을 다시 받는다 |
| [`notifications.ts`](../../../frontend/src/stores/notifications.ts) | 실시간 알림 (최근 200개) | `start` 로 목록을 받고 스트림을 연결한다. 끊기면 `catchUp` 후 5초 뒤 다시 연결한다. `refreshFrom(afterId)` 는 빠진 알림 보완용 |
| [`auth.ts`](../../../frontend/src/stores/auth.ts) | 로그인한 운영자 | 새로고침해도 쿠키가 살아 있으면 `/api/auth/me` 로 다시 채운다 |

**확인 카드와 결과 알림은 두 store 가 이어 준다.** `actions.ts` 의 `noticeFor` 가 `notifications.ts` 의 `latestForOrder` 로 주문별 결과 알림을 찾아 카드 항목에 붙인다. 자세한 기준점(`noticeAfter`)은 [프론트엔드 안내서 3장](../services/frontend.md)에 있다.

## 6. `sse/` — 스트림 연결

파일 2개이다.

| 파일 | 연결 방식 | 하는 일 |
|---|---|---|
| [`chatStream.ts`](../../../frontend/src/sse/chatStream.ts) | `POST` 응답을 SSE 로 읽는다 | 질문을 보내고 `token`·`tool`·`action`·`done`·`error` 이벤트를 핸들러로 넘긴다 |
| [`notificationStream.ts`](../../../frontend/src/sse/notificationStream.ts) | `EventSource` | 알림 스트림 연결. 같은 출처라 쿠키가 자동으로 실린다 |

## 7. `api/` — HTTP 호출과 타입

파일 8개이다. 공통 2개와 서버별 호출 6개로 나뉜다.

| 파일 | 하는 일 |
|---|---|
| [`http.ts`](../../../frontend/src/api/http.ts) | 모든 호출의 공통 함수. `/api` 로 보내고, 에러 응답을 `ApiError` 로 바꾸며, 401 이면 `onUnauthorized` 에 등록된 처리를 부른다 |
| [`types.ts`](../../../frontend/src/api/types.ts) | 서버 API 타입 전부. [06](../../06-api-spec.md)과 1:1 인 계약 파일이다 |

| 파일 | 부르는 서버 API |
|---|---|
| [`agent.ts`](../../../frontend/src/api/agent.ts) | 대화·메시지 조회, 확인 카드 조회·확인·거절·실패 재시도 |
| [`views.ts`](../../../frontend/src/api/views.ts) | readModel 조회 (`/agent/views/*`): 재고, 주문, 보류 요약 |
| [`notifications.ts`](../../../frontend/src/api/notifications.ts) | 알림 목록 |
| [`auth.ts`](../../../frontend/src/api/auth.ts) | 로그인·로그아웃·내 정보 |
| [`policies.ts`](../../../frontend/src/api/policies.ts) | 정책 문서 목록·조회·저장·삭제 |
| [`simulator.ts`](../../../frontend/src/api/simulator.ts) | 주문 몰아 넣기 시작, 진행 상황 조회 |

> `views.ts` 의 값은 원본보다 0.5~2초 늦을 수 있다. 로그인 토큰은 HttpOnly 쿠키라 화면이 직접 다루지 않는다.

## 8. `utils/`

파일 2개이다.

| 파일 | 하는 일 |
|---|---|
| [`id.ts`](../../../frontend/src/utils/id.ts) | UUID v4. 멱등성 키와 `clientMessageId` 에 쓴다 |
| [`smoothText.ts`](../../../frontend/src/utils/smoothText.ts) | 몰려 오는 답변 토큰을 쌓아 두고 화면 갱신마다 나눠 붙인다(밀린 글자의 1/6씩). 움직임 줄이기·가려진 탭이면 바로 붙인다 |

## 더 보기

[프론트엔드 안내서](../services/frontend.md) · [패키지 안내서](README.md) · [10 프론트엔드 명세](../../10-frontend.md) · [06 API 명세](../../06-api-spec.md)
