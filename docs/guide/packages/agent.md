# agent-service 패키지

> 에이전트 서비스의 패키지 9개와 파일 91개가 각각 무슨 일을 하는지 정리한 문서이다. 파일을 열었을 때 찾아보는 사전 역할을 하며, 흐름과 규칙은 [에이전트 안내서](../services/agent.md)가 맡는다.
>
> 경로 기준: `agent-service/src/main/java/com/opstalk/agent/` · 파일 91개 · 담당 사람 1·2 (패키지 단위로 나눈다, [08 2장](../../08-agent-ai.md)) · 코드를 읽고 정리했으며, 담당자 확인이 필요하다

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 질문 하나는 어디를 지나가는가? | `api/ConversationController` → `chat/ChatOrchestrator` → LLM 과 `tools/` → SSE 이다 | 2장, 3장 |
| AI 가 주문을 직접 바꿀 수 있는가? | 아니다. 제안 도구는 카드만 저장하고, 사람이 확인해야 `action/` 이 실행한다 | 3장, 4장 |
| 확인 버튼을 두 번 누르면 어떻게 되는가? | 1단계 선점에서 버전 충돌이 나 두 번째는 409 이다 | 4.1 |
| 도구가 실패하면 대화가 끊기는가? | 아니다. 도구는 예외 대신 값(`ToolResults`)을 돌려준다 | 3장 |

### 핵심 규칙

**1. AI 는 제안만 하고, 사람이 확인해야 실행된다.**

제안 도구 5개는 실행하지 않고 확인 카드만 저장한다 ([ADR-0010](../../adr/0010-ai-proposes-human-confirms.md)). LLM 이 잘못 이해해도 운영자가 카드를 보고 거를 수 있다. <!-- 확인 필요: 추론으로 추가 -->

**2. 제안은 LLM 이 본 값을 믿지 않는다.**

`ProposalService` 가 주문·재고 원본을 다시 조회해 대상을 거른다. readModel 은 원본보다 늦을 수 있어서, 그대로 쓰면 이미 처리된 주문이 카드에 올라올 수 있다. <!-- 확인 필요: 추론으로 추가 -->

**3. 도구는 예외 대신 값을 돌려준다.**

예외를 던지면 대화가 끊기지만, 값이면 LLM 이 설명하거나 되물을 수 있다.

### 전체 그림

![agent-service 패키지](../../diagrams/agent-packages.png)

계층별이 아니라 **기능별**로 나눈다 ([14 1.2](../../14-code-convention.md#12-기능별로-나누는-모듈)). 경로는 세 가지이다.

```
[질문]      api/ConversationController ─▶ chat/ChatOrchestrator ─▶ LLM ─▶ tools/ ─▶ client/·readmodel/·rag/
[카드 확인] api/ActionController ─▶ action/ActionService (선점 ─▶ 실행 ─▶ 결과 기록) ─▶ client/
[정리]      action/PendingActionScheduler ─▶ action/ActionService (만료, 멈춘 작업 재실행)
```

| 패키지 | 파일 | 하는 일 | 하지 않는 일 |
|---|---:|---|---|
| `api` | 11 | HTTP 입구: 대화, 확인 카드, 정책 문서, 현황 조회 | 업무 판단 |
| `chat` | 7 | 채팅 한 바퀴: 기록 → LLM 스트리밍 → SSE → 저장 | 도구 구현 |
| `tools` | 7 | LLM 이 부르는 도구 14개 (조회 8 · 정책 검색 1 · 제안 5) | 쓰기 실행 |
| `action` | 27 | 확인 카드: 제안 저장, 확인 3단계, 후속 제안, 정리 스케줄러 | `chat` 참조 |
| `conversation` | 9 | 대화·메시지 저장 | LLM 호출 |
| `client` | 10 | 주문·재고 서비스 HTTP 호출 | — |
| `readmodel` | 6 | readModel 조회 쿼리 | readModel 쓰기 |
| `rag` | 10 | 정책 문서 적재·임베딩 (pgvector), 검색 (하이브리드·재순위) | 답변 생성 |
| `config` | 7 | 설정 값 (`agent.*`, `services.*`) | — |

`import` 가 서로를 보는 곳은 `chat` ↔ `tools` 한 군데이다.

| 방향 | 무엇을 쓰는가 |
|---|---|
| `chat` → `tools` | 도구 묶음 `AgentTools` 를 등록한다 |
| `tools` → `chat` | `ToolContextKeys`·`ChatStreamSink` 로 대화 ID 와 SSE 출력을 꺼낸다 (그림의 점선) |
| `chat` → `action` | 확인 카드 타입 `ActionCard` 를 SSE 로 내보낸다. `action` 은 `chat` 을 보지 않는다 |

> 두 패키지는 계약 타입만 주고받으므로 순환 초기화 문제는 없다. 진입점 `AgentServiceApplication` 은 위 표의 파일 수에 들어 있지 않다.

## 1. `api/` — HTTP 입구

파일 11개이다. Controller 4개와 요청·응답 record 7개로 나뉜다.

| 파일 | 경로 | 하는 일 |
|---|---|---|
| [`ConversationController`](../../../agent-service/src/main/java/com/opstalk/agent/api/ConversationController.java) | `/agent/conversations` | 시작(`POST`), 목록(`GET`, 페이지), 기록(`GET /{id}/messages`), 질문 보내기(`POST /{id}/messages` → SSE). 모두 본인 대화만 다룬다 |
| [`ActionController`](../../../agent-service/src/main/java/com/opstalk/agent/api/ActionController.java) | `/agent/actions/{id}` | 조회, `confirm`, `reject`, `retry-failed`. 쓰기 3개는 멱등 키가 필수이고, 본인 카드만 다룬다 (403) |
| [`PolicyController`](../../../agent-service/src/main/java/com/opstalk/agent/api/PolicyController.java) | `/agent/policies` | 목록, 조회, `PUT /{docId}` (등록·수정 → 다시 임베딩, 멱등 키), `DELETE` |
| [`ViewController`](../../../agent-service/src/main/java/com/opstalk/agent/api/ViewController.java) | `/agent/views/stocks`, `/orders`, `/stock-short-summary` | 현황 화면용 readModel 조회. 도구와 같은 쿼리를 쓴다 |

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`SendMessageRequest`](../../../agent-service/src/main/java/com/opstalk/agent/api/SendMessageRequest.java) | record | 질문 `text`, `clientMessageId` (같은 값이 다시 오면 처리하지 않는다) |
| [`ConfirmActionRequest`](../../../agent-service/src/main/java/com/opstalk/agent/api/ConfirmActionRequest.java) | record | `selectedItemNos`: 체크된 항목 번호. 생략하면 전부이다 |
| [`PolicyRequest`](../../../agent-service/src/main/java/com/opstalk/agent/api/PolicyRequest.java) | record | 정책 문서 `PUT` 본문 |
| [`ConversationResponse`](../../../agent-service/src/main/java/com/opstalk/agent/api/ConversationResponse.java) | record | 대화 목록 항목. `title` 은 첫 질문 앞부분이다 |
| [`ChatMessageResponse`](../../../agent-service/src/main/java/com/opstalk/agent/api/ChatMessageResponse.java) | record | 대화 기록 한 줄. `action` 은 그 답변이 만든 카드의 최신 상태이다 |
| [`PolicyResponse`](../../../agent-service/src/main/java/com/opstalk/agent/api/PolicyResponse.java) | record | 정책 문서. 목록에서는 본문(`contentMd`)을 뺀다 |
| [`RejectActionResponse`](../../../agent-service/src/main/java/com/opstalk/agent/api/RejectActionResponse.java) | record | 거절 응답 `{status: "REJECTED"}` |

> API 계약의 원본은 [06 6장](../../06-api-spec.md)이다.

## 2. `chat/` — 채팅 한 바퀴

파일 7개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`ChatOrchestrator`](../../../agent-service/src/main/java/com/opstalk/agent/chat/ChatOrchestrator.java) | Component | `begin` 과 `stream` 두 단계로 질문 하나를 처리한다 (아래 흐름) |
| [`ChatStreamSink`](../../../agent-service/src/main/java/com/opstalk/agent/chat/ChatStreamSink.java) | interface | 한 채팅 요청의 SSE 출력 계약: `token`, `toolStart`·`toolEnd`, `action`(확인 카드), `done`, `error`. 사람 1·2 의 경계이다 ([08 11장](../../08-agent-ai.md)) |
| [`SseChatStreamSink`](../../../agent-service/src/main/java/com/opstalk/agent/chat/SseChatStreamSink.java) | class | 위 계약의 `SseEmitter` 구현 |
| [`ChatTurn`](../../../agent-service/src/main/java/com/opstalk/agent/chat/ChatTurn.java) | record | 질문 한 번의 처리 단위: 대화 ID, 운영자, traceId, 질문, 이전 기록, 저장된 질문 ID |
| [`LoggingToolCallback`](../../../agent-service/src/main/java/com/opstalk/agent/chat/LoggingToolCallback.java) | class | 도구 호출마다 이름과 인자를 로그로 남긴다 (`도구 호출 tool=… input=…`). 모델이 무엇을 넣었는지 확인하려는 것 |
| [`SystemPromptProvider`](../../../agent-service/src/main/java/com/opstalk/agent/chat/SystemPromptProvider.java) | Component | `prompts/system-prompt.txt` 를 시작할 때 한 번 읽는다 |
| [`ToolContextKeys`](../../../agent-service/src/main/java/com/opstalk/agent/chat/ToolContextKeys.java) | class | `ToolContext` 키 이름 `sink`, `conversationId`, `operatorId`, `traceId`. 오케스트레이터가 넣고 도구가 꺼낸다 |

```
[begin  — 요청 스레드]  대화 확인 ─▶ 질문 저장          (여기 오류는 일반 JSON 에러)
[stream — SSE]          기록 + 시스템 프롬프트 + 도구 ─▶ ChatModel.stream ─▶ 토큰·도구 이벤트 SSE ─▶ 답변 저장
```

**답변이 실패하면 저장한 질문을 지운다.**

**`SseChatStreamSink` 는 화면이 끊겨도 예외를 던지지 않는다.** 답변은 끝까지 만들어 저장한다. 스레드가 달라도 보내기는 직렬화한다.

**시스템 프롬프트는 매 요청 같은 글자이다.** 글자가 바뀌면 프롬프트 캐시가 깨진다.

## 3. `tools/` — LLM 이 부르는 도구

파일 7개, 도구 14개이다. 조회 8개, 정책 검색 1개, 제안 5개로 나뉜다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`AgentTools`](../../../agent-service/src/main/java/com/opstalk/agent/tools/AgentTools.java) | interface | 도구 묶음 표시. 이것을 구현한 빈의 `@Tool` 메서드가 모든 채팅 요청에 등록된다 |
| [`OrderTools`](../../../agent-service/src/main/java/com/opstalk/agent/tools/OrderTools.java) | Component | 주문 조회 5개 (아래 표) |
| [`StockTools`](../../../agent-service/src/main/java/com/opstalk/agent/tools/StockTools.java) | Component | 재고 조회 3개 (아래 표) |
| [`PolicyTools`](../../../agent-service/src/main/java/com/opstalk/agent/tools/PolicyTools.java) | Component | `searchPolicy`: 정책 문서 검색(`rag/PolicySearch`). 근거가 없으면 없다고 답하게 한다 |
| [`ProposalTools`](../../../agent-service/src/main/java/com/opstalk/agent/tools/ProposalTools.java) | Component | 제안 5개: `proposeOrder`·`proposeReceive`·`proposeRetry`·`proposeShip`·`proposeCancel` |
| [`ToolCalls`](../../../agent-service/src/main/java/com/opstalk/agent/tools/ToolCalls.java) | class | 조회 도구 공통 처리 (아래 목록) |
| [`ToolResults`](../../../agent-service/src/main/java/com/opstalk/agent/tools/ToolResults.java) | class | 예외 대신 돌려주는 값 `NotFound`, `Failure` |

| 조회 도구 | 파일 | 데이터 출처 |
|---|---|---|
| `getOrder`, `findCustomer` | `OrderTools` | 원본 |
| `searchOrders`, `findStockShortOrders`, `summarizeStockShort` | `OrderTools` | readModel |
| `getStock`, `searchProducts` | `StockTools` | 원본 |
| `listStock` | `StockTools` | readModel |

**제안 도구는 실행하지 않는다.** `ProposalService` 로 카드를 저장하고 SSE `action` 으로 보낸 뒤, LLM 에는 요약만 돌려준다.

**새 도구 클래스는 `@Component` 를 달고 `implements AgentTools` 를 하면 끝이다.**

`ToolCalls` 가 조회 도구마다 하는 일은 세 가지이다.
- SSE `tool` 이벤트를 start → end 로 보낸다.
- 다른 스레드에서 대화 traceId 를 다시 연다.
- 서비스·DB·임베딩 실패를 `Failure` 값으로 바꾼다.

> 도구별 쓰임은 [에이전트 안내서](../services/agent.md)가 자세하다.

## 4. `action/` — 확인 카드

파일 27개이다. 흐름 6개, 저장 7개, 단계 사이의 값 9개, 예외 5개로 나뉜다.

### 4.1 흐름을 담당하는 클래스

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`ProposalService`](../../../agent-service/src/main/java/com/opstalk/agent/action/ProposalService.java) | Service | 제안 → 원본 재검증 → 카드 저장. 조회는 트랜잭션 밖에서 하고, 저장만 짧게 한다 |
| [`ActionService`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionService.java) | Service | 조회·확인·거절·실패 재시도. `expireOverdue`, `recoverStuck` 은 스케줄러용이다 |
| [`ActionExecutor`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionExecutor.java) | Component | 확인 2단계. 항목마다 주문·재고 쓰기 API 를 부른다 |
| [`FollowUpProposer`](../../../agent-service/src/main/java/com/opstalk/agent/action/FollowUpProposer.java) | Component | 입고가 끝나면 그 품목의 보류 주문으로 재처리 카드를 만들고 대화에 기록한다 |
| [`FollowUpWriter`](../../../agent-service/src/main/java/com/opstalk/agent/action/FollowUpWriter.java) | Component | 후속 제안의 안내 문장만 LLM 에 맡긴다. 실패·시간 초과면 정해 둔 문장을 쓴다 |
| [`PendingActionScheduler`](../../../agent-service/src/main/java/com/opstalk/agent/action/PendingActionScheduler.java) | Component | 주기 정리 두 가지 (아래 표) |

**확인은 3단계이다.** DB 트랜잭션 안에서 외부 서비스를 부르지 않기 위해서이다. <!-- 확인 필요: 추론으로 추가 -->

```
① 선점     짧은 트랜잭션, PROPOSED → EXECUTING. 버전 충돌이면 409
② 실행     트랜잭션 밖. 항목 하나가 실패해도 계속하고, 실패는 항목 결과로 남긴다
③ 결과 기록 DONE · PARTIAL · FAILED
```

**후속 제안의 대상은 LLM 이 아니라 코드가 정책 순서로 고른다.**

| 정리 대상 | 하는 일 |
|---|---|
| 확인 시간이 지난 `PROPOSED` | `EXPIRED` 로 바꾼다 |
| 너무 오래 `EXECUTING` 인 작업 | 같은 멱등 키로 다시 실행한다 (서버가 실행 중 죽은 경우) |

> 근거는 [ADR-0010](../../adr/0010-ai-proposes-human-confirms.md)이다.

### 4.2 저장되는 것 (엔티티·enum)

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`PendingAction`](../../../agent-service/src/main/java/com/opstalk/agent/action/PendingAction.java) | Entity | 확인 작업 = 제안 1건 = 카드 1장. `@Version` 낙관적 락을 쓴다. 본인 확인은 `checkOwner` 이다 |
| [`PendingActionItem`](../../../agent-service/src/main/java/com/opstalk/agent/action/PendingActionItem.java) | Entity | 카드 항목 한 줄 (작업 1 : 항목 N). 체크를 해제하면 실행하지 않는다 |
| [`PendingActionRepository`](../../../agent-service/src/main/java/com/opstalk/agent/action/PendingActionRepository.java) | interface (JPA) | 만료 대상 ID(`findOverdueIds`), 오래 실행 중인 ID(`findExecutingIdsBefore`) |
| [`ActionStatus`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionStatus.java) | enum | `PROPOSED`·`EXECUTING`·`DONE`·`PARTIAL`·`FAILED`·`REJECTED`·`EXPIRED` ([03 3장](../../03-domain-state.md)) |
| [`ItemStatus`](../../../agent-service/src/main/java/com/opstalk/agent/action/ItemStatus.java) | enum | `WAITING`·`DONE`·`FAILED`·`SKIPPED` |
| [`ActionType`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionType.java) | enum | `ORDER`·`RECEIVE`·`RETRY`·`SHIP`·`CANCEL`. 제안 도구와 1:1 이다 |
| [`ItemParams`](../../../agent-service/src/main/java/com/opstalk/agent/action/ItemParams.java) | record | 항목 실행 값 (JSONB). 종류마다 쓰는 필드만 채운다 (아래 표) |

`PendingAction` 의 상태 전이 메서드는 6개이다: `startExecution`, `restartFailed`, `claimForRecovery`, `finish`, `reject`, `expireIfOverdue`.

| `ActionType` | `ItemParams` 에 쓰는 필드 |
|---|---|
| `ORDER` | 거래처, 품목, 수량 |
| `RECEIVE` | 품목, 수량, 메모 |
| `RETRY`, `SHIP`, `CANCEL` | 주문 ID |

> 카드 상태 전이 표의 원본은 [03 3장](../../03-domain-state.md)이다.

### 4.3 단계 사이를 오가는 값

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`ActionCard`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionCard.java) | record | 확인 카드 JSON. 화면 `types.ts` 의 `ActionCard` 와 1:1 이다 |
| [`ActionItem`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionItem.java) | record | 카드 항목: 표시 문구, 경고, 결과 ID, 실패 코드 |
| [`ActionResult`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionResult.java) | record | 확인·재시도 응답. 체크 해제 항목까지 모두 담아 화면이 카드를 다시 그린다. `followUp` 이 붙을 수 있다 |
| [`FollowUp`](../../../agent-service/src/main/java/com/opstalk/agent/action/FollowUp.java) | record | 확인 응답에 붙는 후속 제안 (안내 문장 + 재처리 카드) |
| [`Basis`](../../../agent-service/src/main/java/com/opstalk/agent/action/Basis.java) | record | 제안 근거: 정책 문서 제목과 절 |
| [`Proposal`](../../../agent-service/src/main/java/com/opstalk/agent/action/Proposal.java) | sealed interface | 제안 결과. `Proposed`(카드를 만듦) 또는 `NotProposed`(이유, 후보 거래처)이며, 둘 다 제외된 대상 목록을 담는다 |
| [`ExecutionPlan`](../../../agent-service/src/main/java/com/opstalk/agent/action/ExecutionPlan.java) | record | 1단계에서 꺼낸 실행 계획. 2단계는 DB 없이 이 값만으로 호출한다. 항목별 멱등 키는 `actionId:itemNo` 이다 |
| [`ItemRun`](../../../agent-service/src/main/java/com/opstalk/agent/action/ItemRun.java) | record | 실행할 항목 하나. 엔티티 대신 트랜잭션 밖으로 넘기는 값이다 |
| [`ItemResult`](../../../agent-service/src/main/java/com/opstalk/agent/action/ItemResult.java) | record | 항목 실행 결과. 실패 코드는 서비스의 `ErrorCode` 이고, 연결 실패·5xx 는 `DOWNSTREAM_FAILED` 이다 |

> `ActionCard` 를 바꾸면 06, `types.ts`, `ActionCardContractTest` 를 함께 고친다.

### 4.4 예외

| 예외 | HTTP | 언제 |
|---|---|---|
| [`ActionNotFoundException`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionNotFoundException.java) | 404 | 없는 작업 |
| [`ActionForbiddenException`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionForbiddenException.java) | 403 | 다른 운영자의 카드 |
| [`ActionAlreadyHandledException`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionAlreadyHandledException.java) | 409 | 이미 처리됐거나 실행 중 (더블클릭, 탭 두 개) |
| [`ActionExpiredException`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionExpiredException.java) | 409 | 확인 시간(5분)이 지났을 때 |
| [`InvalidSelectionException`](../../../agent-service/src/main/java/com/opstalk/agent/action/InvalidSelectionException.java) | 400 | 선택 항목이 비었거나 카드에 없을 때 |

## 5. `conversation/` — 대화·메시지 저장

파일 9개이다. 서비스 1개, 엔티티·값 4개, 저장소 2개, 예외 2개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`ConversationService`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/ConversationService.java) | Service | 대화 시작·목록, `requireOwned`(남의 대화는 404), 기록 조회(`history`, LLM 용 `recent`), 질문·답변·후속 제안 저장, 실패한 질문 지우기 |
| [`Conversation`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/Conversation.java) | Entity | 운영자 한 명의 대화. `isOwnedBy` |
| [`Message`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/Message.java) | Entity | 메시지. LLM 에 다시 보낼 기록이자 화면 복원용이다 |
| [`MessageContent`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/MessageContent.java) | record | `message.content` (JSONB). 지금은 텍스트만 담는다 |
| [`MessageRole`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/MessageRole.java) | enum | `USER`·`ASSISTANT`·`TOOL`·`SYSTEM_EVENT`. 화면에는 앞의 두 개만 보인다 |
| [`ConversationRepository`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/ConversationRepository.java) | interface (JPA) | 운영자별 대화, 최근 순 |
| [`MessageRepository`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/MessageRepository.java) | interface (JPA) | 대화의 메시지 (역할 필터), 최근 N개 |

| 예외 | HTTP | 언제 |
|---|---|---|
| [`ConversationNotFoundException`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/ConversationNotFoundException.java) | 404 | 없거나 남의 대화. 존재 여부를 알려 주지 않는다 |
| [`DuplicateMessageException`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/DuplicateMessageException.java) | 409 | 같은 `clientMessageId`. 스트림을 열기 전에 난다 |

## 6. `client/` — 주문·재고 서비스 호출

파일 10개이다. 조회는 도구·제안 검증용이고, 쓰기는 확인 카드 실행용이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`OrderClient`](../../../agent-service/src/main/java/com/opstalk/agent/client/OrderClient.java) | Component | 주문 서비스: 조회(`get`, `getAll`, `findCustomers`), 쓰기(등록·재처리·출고·취소) |
| [`StockClient`](../../../agent-service/src/main/java/com/opstalk/agent/client/StockClient.java) | Component | 재고 서비스: `get`, `searchProducts`, 쓰기 `receive` |
| [`ClientConfig`](../../../agent-service/src/main/java/com/opstalk/agent/client/ClientConfig.java) | Config | 두 서비스용 `RestClient`. traceId 를 `X-Trace-Id` 로 넘기고, 연결·응답 시간을 제한한다 |
| [`ServiceErrorException`](../../../agent-service/src/main/java/com/opstalk/agent/client/ServiceErrorException.java) | Exception | 서비스가 4xx 로 거절한 쓰기. 응답의 `code`·`message` 를 그대로 담아 카드 항목 실패 사유로 보여 준다 |
| `client/` 응답 record (6) | record | 서비스 응답 중 쓰는 부분: `OrderView`, `CustomerView`, `OrderCommandResult`, `StockView`, `ProductView`, `ReceiptResult` |

**쓰기는 멱등 키 `actionId:itemNo` 와 운영자 ID 를 넘긴다.** 그래서 멈춘 작업을 다시 실행해도 같은 항목이 두 번 실행되지 않는다. <!-- 확인 필요: 추론으로 추가 -->

| 실패 | 조회에서 | 쓰기에서 |
|---|---|---|
| 없는 대상 (404) | 빈 값 | `ServiceErrorException` |
| 그 밖의 4xx | 예외 그대로 | `ServiceErrorException` |
| 연결 실패·5xx | 예외 그대로 | `DOWNSTREAM_FAILED` (4.3 `ItemResult`) |

> `ReceiptResult` 는 입고 직후 `snapshot` 을 담고, 후속 제안이 쓴다.

## 7. `readmodel/` — readModel 조회

파일 6개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`ReadModelQueries`](../../../agent-service/src/main/java/com/opstalk/agent/readmodel/ReadModelQueries.java) | Component | `listStock`, `searchOrders`, `findStockShortOrders`, `stockShortOf`, `summarizeStockShort`. 도구와 현황 API 가 같은 쿼리를 쓴다 |
| `readmodel/` 결과 record (5) | record | 아래 표 |

| 결과 record | 담는 것 |
|---|---|
| `StockRow` | 재고 한 행 |
| `OrderStatusRow` | 주문 한 행 |
| `StockShortOrderRow` | 보류 주문 + 가용재고 |
| `StockShortSummaryRow` | 품목별 보류 요약 |
| `StockShortage` | 품목 하나의 보류 수·수량 |

**`readmodel` 스키마는 SELECT 만 가능하다.** 쓰는 쪽은 프로젝터뿐이다.

> 쓰는 쪽(프로젝터)은 [readmodel.md](readmodel.md), 표 정의의 원본은 [09 readModel](../../09-readmodel.md)이다.

## 8. `rag/` — 정책 문서

파일 10개이다. 적재 7개, 검색 3개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`PolicyIngestor`](../../../agent-service/src/main/java/com/opstalk/agent/rag/PolicyIngestor.java) | Service | 정책 문서 적재 (아래 흐름). 원본 표와 조각을 한 트랜잭션에서 바꾼다 |
| [`MarkdownSections`](../../../agent-service/src/main/java/com/opstalk/agent/rag/MarkdownSections.java) | class | `## ` 제목 단위로 나누고, 본문 앞에 문서·절 제목을 붙인다. 짧은 절도 검색되게 하기 위해서이다 |
| [`PolicySeeder`](../../../agent-service/src/main/java/com/opstalk/agent/rag/PolicySeeder.java) | Component | 기동 시 정책 문서가 없으면 `classpath:policies/*.md` 를 적재한다. 전부 넣거나 하나도 넣지 않는다 |
| [`PolicyDocument`](../../../agent-service/src/main/java/com/opstalk/agent/rag/PolicyDocument.java) | Entity | 정책 문서 원본 (목록·재적재·삭제용). 조각은 `vector_store` 에 있다 |
| [`PolicyDocumentRepository`](../../../agent-service/src/main/java/com/opstalk/agent/rag/PolicyDocumentRepository.java) | interface (JPA) | 문서 목록 (`docId` 순) |
| [`EmbeddingUnavailableException`](../../../agent-service/src/main/java/com/opstalk/agent/rag/EmbeddingUnavailableException.java) | Exception | 임베딩 호출 실패 → 503 `LLM_UNAVAILABLE` |
| [`PolicyNotFoundException`](../../../agent-service/src/main/java/com/opstalk/agent/rag/PolicyNotFoundException.java) | Exception | 없는 정책 문서 → 공통 404 `NOT_FOUND` |
| [`PolicySearch`](../../../agent-service/src/main/java/com/opstalk/agent/rag/PolicySearch.java) | Component | 정책 조각 검색. 방식은 `VECTOR`·`HYBRID`·`HYBRID_RERANK` (아래 흐름) |
| [`KeywordScorer`](../../../agent-service/src/main/java/com/opstalk/agent/rag/KeywordScorer.java) | class | 글자 일치 점수 (BM25). 한글은 글자 2개씩, 영문·숫자는 낱말로 자른다 |
| [`PolicyReranker`](../../../agent-service/src/main/java/com/opstalk/agent/rag/PolicyReranker.java) | Component | 하이브리드 후보 중 답이 되는 조각을 LLM 이 고른다. 실패·시간 초과면 `null` → 하이브리드 결과 |

```
절 단위 분할 ─▶ 긴 절은 토큰 분할 ─▶ 임베딩 ─▶ vector_store   (같은 docId 면 기존 조각을 지우고 새로 넣는다)
```

**임베딩이 실패하면 롤백되어 기존 문서는 그대로 남는다.**

```
질문 ─┬▶ 임베딩 순위 ─┐
      └▶ BM25 순위 ───┴▶ RRF 합침 ─▶ 상위 8개 ─▶ LLM 재순위 ─▶ 최대 4개   (재순위 실패면 하이브리드 상위 4개)
```

비교와 결정은 [ai-eval.md](../../ai-eval.md) 4장이다.

## 9. `config/` 와 진입점

파일 8개이다. 설정 값 5개, 설정 2개, 진입점 1개이다.

| 파일 | 종류 | 접두어 | 담는 값 |
|---|---|---|---|
| [`AgentProperties`](../../../agent-service/src/main/java/com/opstalk/agent/config/AgentProperties.java) | Properties | `agent.*` | LLM 에 다시 보내는 기록 수, 답변 스트림 최대 시간 |
| [`ActionProperties`](../../../agent-service/src/main/java/com/opstalk/agent/config/ActionProperties.java) | Properties | `agent.action.*` | 확인 가능 시간, 카드 최대 항목 수, 정리 주기, 실행 중 잔류 판단 시간 |
| [`FollowUpProperties`](../../../agent-service/src/main/java/com/opstalk/agent/config/FollowUpProperties.java) | Properties | `agent.follow-up.*` | 켜기, 안내 문장·정책 검색 시간 한도 |
| [`PolicyProperties`](../../../agent-service/src/main/java/com/opstalk/agent/config/PolicyProperties.java) | Properties | `agent.policy.*` | 시드 적재, 검색 조각 수, 유사도 하한, 검색 방식, 재순위 후보 수·시간 한도 |
| [`ServicesProperties`](../../../agent-service/src/main/java/com/opstalk/agent/config/ServicesProperties.java) | Properties | `services.*` | 주문·재고 주소, 연결·응답 시간 제한 |

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`ChatConfig`](../../../agent-service/src/main/java/com/opstalk/agent/config/ChatConfig.java) | Config | UTC `Clock` 빈 |
| [`SchedulingConfig`](../../../agent-service/src/main/java/com/opstalk/agent/config/SchedulingConfig.java) | Config | `@EnableScheduling` (확인 작업 정리) |
| [`AgentServiceApplication`](../../../agent-service/src/main/java/com/opstalk/agent/AgentServiceApplication.java) | class | Spring Boot 진입점. `@ConfigurationPropertiesScan` 으로 위 설정 값을 등록한다 |

> 설정 기본값은 [에이전트 안내서](../services/agent.md)와 `application.yml` 에 있다.

## 더 보기

[에이전트 안내서](../services/agent.md) · [패키지 안내서](README.md) · [08 에이전트 AI](../../08-agent-ai.md) · [06 6장 API](../../06-api-spec.md)
