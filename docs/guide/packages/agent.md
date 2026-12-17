# agent-service 패키지

> 에이전트 서비스의 모든 패키지와 파일입니다. 흐름과 규칙은 [에이전트 안내서](../services/agent.md)에 있습니다.
>
> 경로 기준: `agent-service/src/main/java/com/opstalk/agent/` · 파일 91개 · 담당 사람 1·2 (패키지 단위로 나눔, [08 2장](../../08-agent-ai.md)) · 코드를 읽고 정리함, 담당자 확인 필요

## 1. 한눈에

![agent-service 패키지](../../diagrams/agent-packages.png)

계층별이 아니라 **기능별**로 나눕니다 ([14 1.2](../../14-code-convention.md#12-기능별로-나누는-모듈)).

| 패키지 | 파일 | 하는 일 |
|---|---:|---|
| `api` | 11 | HTTP 입구: 대화, 확인 카드, 정책 문서, 현황 조회 |
| `chat` | 6 | 채팅 한 바퀴: 기록 → LLM 스트리밍 → SSE → 저장 |
| `tools` | 7 | LLM 이 부르는 도구 14개 (조회 8 · 정책 검색 1 · 제안 5) |
| `action` | 27 | 확인 카드: 제안 저장, 확인 3단계, 후속 제안, 정리 스케줄러 |
| `conversation` | 9 | 대화·메시지 저장 |
| `client` | 10 | 주문·재고 서비스 HTTP 호출 |
| `readmodel` | 6 | readModel 조회 쿼리 |
| `rag` | 7 | 정책 문서 적재·임베딩 (pgvector) |
| `config` | 7 | 설정 값 (`agent.*`, `services.*`) |

`import` 가 서로를 보는 곳은 `chat` ↔ `tools` 한 군데입니다. `chat` 은 도구 묶음(`AgentTools`)을 등록하고, `tools` 는 `chat` 의 `ToolContextKeys`·`ChatStreamSink` 로 대화 ID·SSE 출력을 꺼냅니다 (그림의 점선). 계약 타입만 주고받으므로 순환 초기화 문제는 없습니다.

그 밖에 `chat` → `action` 은 확인 카드 타입(`ActionCard`)을 SSE 로 내보내기 위한 것이고, `action` 은 `chat` 을 보지 않습니다.

## 2. `api/` — HTTP 입구

| 파일 | 종류 | 설명 |
|---|---|---|
| [`ConversationController`](../../../agent-service/src/main/java/com/opstalk/agent/api/ConversationController.java) | Controller | `/agent/conversations`: 시작(`POST`), 목록(`GET`, 페이지), 기록(`GET /{id}/messages`), 질문 보내기(`POST /{id}/messages` → SSE). 모두 본인 대화만 |
| [`ActionController`](../../../agent-service/src/main/java/com/opstalk/agent/api/ActionController.java) | Controller | `/agent/actions/{id}`: 조회, `confirm`, `reject`, `retry-failed`. 쓰기 3개는 멱등 키 필수, 본인 카드만(403) |
| [`PolicyController`](../../../agent-service/src/main/java/com/opstalk/agent/api/PolicyController.java) | Controller | `/agent/policies`: 목록, 조회, `PUT /{docId}`(등록·수정 → 다시 임베딩, 멱등 키), `DELETE` |
| [`ViewController`](../../../agent-service/src/main/java/com/opstalk/agent/api/ViewController.java) | Controller | `/agent/views/stocks`, `/orders`, `/stock-short-summary`: 현황 화면용 readModel 조회. 도구와 같은 쿼리 |
| [`SendMessageRequest`](../../../agent-service/src/main/java/com/opstalk/agent/api/SendMessageRequest.java) | record | 질문 `text`, `clientMessageId`(같은 값이 다시 오면 처리 안 함) |
| [`ConfirmActionRequest`](../../../agent-service/src/main/java/com/opstalk/agent/api/ConfirmActionRequest.java) | record | `selectedItemNos`: 체크된 항목 번호. 생략하면 전부 |
| [`PolicyRequest`](../../../agent-service/src/main/java/com/opstalk/agent/api/PolicyRequest.java) | record | 정책 문서 `PUT` 본문 |
| [`ConversationResponse`](../../../agent-service/src/main/java/com/opstalk/agent/api/ConversationResponse.java) | record | 대화 목록 항목. `title` 은 첫 질문 앞부분 |
| [`ChatMessageResponse`](../../../agent-service/src/main/java/com/opstalk/agent/api/ChatMessageResponse.java) | record | 대화 기록 한 줄. `action` 은 그 답변이 만든 카드의 **최신 상태** |
| [`PolicyResponse`](../../../agent-service/src/main/java/com/opstalk/agent/api/PolicyResponse.java) | record | 정책 문서. 목록에서는 본문(`contentMd`)을 뺌 |
| [`RejectActionResponse`](../../../agent-service/src/main/java/com/opstalk/agent/api/RejectActionResponse.java) | record | 거절 응답 `{status: "REJECTED"}` |

API 계약은 [06 6장](../../06-api-spec.md) 이 원본입니다.

## 3. `chat/` — 채팅 한 바퀴

| 파일 | 종류 | 설명 |
|---|---|---|
| [`ChatOrchestrator`](../../../agent-service/src/main/java/com/opstalk/agent/chat/ChatOrchestrator.java) | Component | `begin`: 요청 스레드에서 대화 확인·질문 저장(여기 오류는 일반 JSON 에러). `stream`: 기록 + 시스템 프롬프트 + 도구로 `ChatModel.stream` → 토큰·도구 이벤트를 SSE 로 → 답변 저장. 답변 실패면 질문을 지움 |
| [`ChatStreamSink`](../../../agent-service/src/main/java/com/opstalk/agent/chat/ChatStreamSink.java) | interface | 한 채팅 요청의 SSE 출력 계약: `token`, `toolStart`·`toolEnd`, `action`(확인 카드), `done`, `error`. 사람 1·2 의 경계 ([08 11장](../../08-agent-ai.md)) |
| [`SseChatStreamSink`](../../../agent-service/src/main/java/com/opstalk/agent/chat/SseChatStreamSink.java) | class | 위의 `SseEmitter` 구현. 스레드가 달라도 보내기를 직렬화하고, 화면이 끊겨도 예외를 던지지 않음(답변은 끝까지 저장) |
| [`ChatTurn`](../../../agent-service/src/main/java/com/opstalk/agent/chat/ChatTurn.java) | record | 질문 한 번의 처리 단위: 대화 ID, 운영자, traceId, 질문, 이전 기록, 저장된 질문 ID |
| [`SystemPromptProvider`](../../../agent-service/src/main/java/com/opstalk/agent/chat/SystemPromptProvider.java) | Component | `prompts/system-prompt.txt` 를 시작할 때 한 번 읽음. 매 요청 같은 글자(프롬프트 캐시가 깨지지 않게) |
| [`ToolContextKeys`](../../../agent-service/src/main/java/com/opstalk/agent/chat/ToolContextKeys.java) | class | `ToolContext` 키 이름 `sink`, `conversationId`, `operatorId`, `traceId`. 오케스트레이터가 넣고 도구가 꺼냄 |

## 4. `tools/` — LLM 이 부르는 도구

모든 도구는 예외 대신 값(`ToolResults`)을 돌려줍니다. 예외를 던지면 대화가 끊기지만, 값이면 LLM 이 설명하거나 되물을 수 있기 때문입니다.

| 파일 | 종류 | 설명 |
|---|---|---|
| [`AgentTools`](../../../agent-service/src/main/java/com/opstalk/agent/tools/AgentTools.java) | interface | 도구 묶음 표시. 이것을 구현한 빈의 `@Tool` 메서드가 모든 채팅 요청에 등록됨. 새 도구 클래스는 `@Component` + `implements AgentTools` 면 끝 |
| [`OrderTools`](../../../agent-service/src/main/java/com/opstalk/agent/tools/OrderTools.java) | Component | 주문 조회 5개: `getOrder`(원본), `searchOrders`·`findStockShortOrders`·`summarizeStockShort`(readModel), `findCustomer`(원본) |
| [`StockTools`](../../../agent-service/src/main/java/com/opstalk/agent/tools/StockTools.java) | Component | 재고 조회 3개: `getStock`(원본), `listStock`(readModel), `searchProducts`(원본) |
| [`PolicyTools`](../../../agent-service/src/main/java/com/opstalk/agent/tools/PolicyTools.java) | Component | `searchPolicy`: 정책 문서 벡터 검색. 근거가 없으면 없다고 답하게 함 |
| [`ProposalTools`](../../../agent-service/src/main/java/com/opstalk/agent/tools/ProposalTools.java) | Component | 제안 5개: `proposeOrder`·`proposeReceive`·`proposeRetry`·`proposeShip`·`proposeCancel`. **실행하지 않음.** `ProposalService` 로 카드를 저장하고 SSE `action` 으로 보낸 뒤 LLM 에는 요약만 |
| [`ToolCalls`](../../../agent-service/src/main/java/com/opstalk/agent/tools/ToolCalls.java) | class | 조회 도구 공통 처리: SSE `tool` start→end, 다른 스레드에서 대화 traceId 다시 열기, 서비스·DB·임베딩 실패를 `Failure` 값으로 |
| [`ToolResults`](../../../agent-service/src/main/java/com/opstalk/agent/tools/ToolResults.java) | class | 예외 대신 돌려주는 값 `NotFound`, `Failure` |

도구별 데이터 출처(원본/readModel)와 쓰임은 [에이전트 안내서](../services/agent.md) 가 자세합니다.

## 5. `action/` — 확인 카드

AI 는 제안만 하고 사람이 확인해야 실행됩니다 ([ADR-0010](../../adr/0010-ai-proposes-human-confirms.md)). 파일이 가장 많아 역할별로 나눠 봅니다.

**흐름을 담당하는 클래스**

| 파일 | 종류 | 설명 |
|---|---|---|
| [`ProposalService`](../../../agent-service/src/main/java/com/opstalk/agent/action/ProposalService.java) | Service | 제안 → 원본 재검증 → 카드 저장. LLM 이 본 값을 믿지 않고 주문·재고 원본을 다시 조회해 대상을 거름. 조회는 트랜잭션 밖, 저장만 짧게 |
| [`ActionService`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionService.java) | Service | 조회·확인·거절·실패 재시도. 확인은 **3단계**: ① 선점(짧은 트랜잭션, `PROPOSED → EXECUTING`, 버전 충돌이면 409) ② 실행(트랜잭션 밖) ③ 결과 기록. `expireOverdue`, `recoverStuck` 은 스케줄러용 |
| [`ActionExecutor`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionExecutor.java) | Component | 2단계: 항목마다 주문·재고 쓰기 API 호출. 항목 하나가 실패해도 계속하고, 실패는 항목 결과로 |
| [`FollowUpProposer`](../../../agent-service/src/main/java/com/opstalk/agent/action/FollowUpProposer.java) | Component | 입고가 끝나면 그 품목의 보류 주문을 **코드가** 정책 순서로 골라 재처리 카드를 만들고 대화에 기록 |
| [`FollowUpWriter`](../../../agent-service/src/main/java/com/opstalk/agent/action/FollowUpWriter.java) | Component | 후속 제안 안내 문장만 LLM 에 맡김. 실패·시간 초과면 정해 둔 문장 |
| [`PendingActionScheduler`](../../../agent-service/src/main/java/com/opstalk/agent/action/PendingActionScheduler.java) | Component | 주기 정리: 확인 시간이 지난 `PROPOSED` → `EXPIRED`, 너무 오래 `EXECUTING` 인 작업은 같은 멱등 키로 다시 실행(서버가 실행 중 죽은 경우) |

**저장되는 것 (엔티티·enum)**

| 파일 | 종류 | 설명 |
|---|---|---|
| [`PendingAction`](../../../agent-service/src/main/java/com/opstalk/agent/action/PendingAction.java) | Entity | 확인 작업 = 제안 1건 = 카드 1장. 상태 전이 메서드(`startExecution`, `restartFailed`, `claimForRecovery`, `finish`, `reject`, `expireIfOverdue`), 본인 확인 `checkOwner`, `@Version` 낙관적 락 |
| [`PendingActionItem`](../../../agent-service/src/main/java/com/opstalk/agent/action/PendingActionItem.java) | Entity | 카드 항목 한 줄(작업 1 : 항목 N). 체크 해제하면 실행 안 함 |
| [`PendingActionRepository`](../../../agent-service/src/main/java/com/opstalk/agent/action/PendingActionRepository.java) | interface (JPA) | 만료 대상 ID(`findOverdueIds`), 오래 실행 중인 ID(`findExecutingIdsBefore`) |
| [`ActionStatus`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionStatus.java) | enum | `PROPOSED`·`EXECUTING`·`DONE`·`PARTIAL`·`FAILED`·`REJECTED`·`EXPIRED` ([03 3장](../../03-domain-state.md)) |
| [`ItemStatus`](../../../agent-service/src/main/java/com/opstalk/agent/action/ItemStatus.java) | enum | `WAITING`·`DONE`·`FAILED`·`SKIPPED` |
| [`ActionType`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionType.java) | enum | `ORDER`·`RECEIVE`·`RETRY`·`SHIP`·`CANCEL` (제안 도구와 1:1) |
| [`ItemParams`](../../../agent-service/src/main/java/com/opstalk/agent/action/ItemParams.java) | record | 항목 실행 값(JSONB). 종류마다 쓰는 필드만: ORDER 는 거래처·품목·수량, RECEIVE 는 품목·수량·메모, 나머지는 주문 ID |

**단계 사이를 오가는 값**

| 파일 | 종류 | 설명 |
|---|---|---|
| [`ActionCard`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionCard.java) | record | 확인 카드 JSON. 화면 `types.ts` 의 `ActionCard` 와 1:1 (바꾸면 06·types.ts·`ActionCardContractTest` 함께) |
| [`ActionItem`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionItem.java) | record | 카드 항목: 표시 문구, 경고, 결과 ID, 실패 코드 |
| [`ActionResult`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionResult.java) | record | 확인·재시도 응답. 체크 해제 항목까지 모두 담아 화면이 카드를 다시 그림. `followUp` 이 붙을 수 있음 |
| [`FollowUp`](../../../agent-service/src/main/java/com/opstalk/agent/action/FollowUp.java) | record | 확인 응답에 붙는 후속 제안(안내 문장 + 재처리 카드) |
| [`Basis`](../../../agent-service/src/main/java/com/opstalk/agent/action/Basis.java) | record | 제안 근거: 정책 문서 제목과 절 |
| [`Proposal`](../../../agent-service/src/main/java/com/opstalk/agent/action/Proposal.java) | sealed interface | 제안 결과: `Proposed`(카드 만듦) 또는 `NotProposed`(이유, 후보 거래처), 둘 다 제외된 대상 목록 포함 |
| [`ExecutionPlan`](../../../agent-service/src/main/java/com/opstalk/agent/action/ExecutionPlan.java) | record | 1단계에서 꺼낸 실행 계획. 2단계는 DB 없이 이 값만으로 호출. 항목별 멱등 키 `actionId:itemNo` |
| [`ItemRun`](../../../agent-service/src/main/java/com/opstalk/agent/action/ItemRun.java) | record | 실행할 항목 하나(엔티티 대신 트랜잭션 밖으로 넘기는 값) |
| [`ItemResult`](../../../agent-service/src/main/java/com/opstalk/agent/action/ItemResult.java) | record | 항목 실행 결과. 실패 코드는 서비스의 `ErrorCode`, 연결 실패·5xx 는 `DOWNSTREAM_FAILED` |

**예외**

| 파일 | 종류 | 설명 |
|---|---|---|
| [`ActionNotFoundException`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionNotFoundException.java) | Exception | 없는 작업 → 404 |
| [`ActionForbiddenException`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionForbiddenException.java) | Exception | 다른 운영자의 카드 → 403 |
| [`ActionAlreadyHandledException`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionAlreadyHandledException.java) | Exception | 이미 처리됐거나 실행 중 → 409 (더블클릭, 탭 두 개) |
| [`ActionExpiredException`](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionExpiredException.java) | Exception | 확인 시간(5분) 지남 → 409 |
| [`InvalidSelectionException`](../../../agent-service/src/main/java/com/opstalk/agent/action/InvalidSelectionException.java) | Exception | 선택 항목이 비었거나 카드에 없음 → 400 |

## 6. `conversation/` — 대화·메시지 저장

| 파일 | 종류 | 설명 |
|---|---|---|
| [`ConversationService`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/ConversationService.java) | Service | 대화 시작·목록, `requireOwned`(남의 대화는 404), 기록 조회(`history`, LLM 용 `recent`), 질문·답변·후속 제안 저장, 실패한 질문 지우기 |
| [`Conversation`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/Conversation.java) | Entity | 운영자 한 명의 대화. `isOwnedBy` |
| [`Message`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/Message.java) | Entity | 메시지. LLM 에 다시 보낼 기록이자 화면 복원용 |
| [`MessageContent`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/MessageContent.java) | record | `message.content`(JSONB). 지금은 텍스트만 |
| [`MessageRole`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/MessageRole.java) | enum | `USER`·`ASSISTANT`·`TOOL`·`SYSTEM_EVENT`. 화면에는 앞의 두 개만 |
| [`ConversationRepository`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/ConversationRepository.java) | interface (JPA) | 운영자별 대화, 최근 순 |
| [`MessageRepository`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/MessageRepository.java) | interface (JPA) | 대화의 메시지(역할 필터), 최근 N개 |
| [`ConversationNotFoundException`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/ConversationNotFoundException.java) | Exception | 없거나 남의 대화 → 404 (존재 여부를 알려 주지 않음) |
| [`DuplicateMessageException`](../../../agent-service/src/main/java/com/opstalk/agent/conversation/DuplicateMessageException.java) | Exception | 같은 `clientMessageId` → 409 (스트림을 열기 전에 남) |

## 7. `client/` — 주문·재고 서비스 호출

조회는 도구·제안 검증용, 쓰기는 확인 카드 실행용입니다. 조회에서 없는 대상(404)은 빈 값, 그 밖의 실패는 예외 그대로입니다.

| 파일 | 종류 | 설명 |
|---|---|---|
| [`OrderClient`](../../../agent-service/src/main/java/com/opstalk/agent/client/OrderClient.java) | Component | 주문 서비스: 조회(`get`, `getAll`, `findCustomers`), 쓰기(등록·재처리·출고·취소). 쓰기는 멱등 키 `actionId:itemNo` 와 운영자 ID 를 넘김 |
| [`StockClient`](../../../agent-service/src/main/java/com/opstalk/agent/client/StockClient.java) | Component | 재고 서비스: `get`, `searchProducts`, 쓰기 `receive` |
| [`ClientConfig`](../../../agent-service/src/main/java/com/opstalk/agent/client/ClientConfig.java) | Config | 두 서비스용 `RestClient`. traceId 를 `X-Trace-Id` 로 넘기고, 연결·응답 시간 제한 |
| [`ServiceErrorException`](../../../agent-service/src/main/java/com/opstalk/agent/client/ServiceErrorException.java) | Exception | 서비스가 4xx 로 거절한 쓰기. 응답의 `code`·`message` 를 그대로 담아 카드 항목 실패 사유로 보여 줌 |
| `client/` 응답 record (6) | record | 서비스 응답 중 쓰는 부분: `OrderView`, `CustomerView`, `OrderCommandResult`, `StockView`, `ProductView`, `ReceiptResult`(입고 직후 `snapshot` 포함, 후속 제안이 씀) |

## 8. `readmodel/` — readModel 조회

| 파일 | 종류 | 설명 |
|---|---|---|
| [`ReadModelQueries`](../../../agent-service/src/main/java/com/opstalk/agent/readmodel/ReadModelQueries.java) | Component | `listStock`, `searchOrders`, `findStockShortOrders`, `stockShortOf`, `summarizeStockShort`. 도구와 현황 API 가 같은 쿼리. `readmodel` 스키마는 SELECT 만 가능 |
| `readmodel/` 결과 record (5) | record | `StockRow`, `OrderStatusRow`, `StockShortOrderRow`(보류 주문 + 가용재고), `StockShortSummaryRow`(품목별 보류 요약), `StockShortage`(품목 하나의 보류 수·수량) |

쓰는 쪽(프로젝터)은 [readmodel.md](readmodel.md), 표 정의는 [09 readModel](../../09-readmodel.md) 에 있습니다.

## 9. `rag/` — 정책 문서

| 파일 | 종류 | 설명 |
|---|---|---|
| [`PolicyIngestor`](../../../agent-service/src/main/java/com/opstalk/agent/rag/PolicyIngestor.java) | Service | 적재: 절 단위 분할 → 긴 절은 토큰 분할 → 임베딩 → `vector_store`. 같은 `docId` 면 기존 조각을 지우고 새로. 원본 표와 조각을 한 트랜잭션에서 바꿈 |
| [`MarkdownSections`](../../../agent-service/src/main/java/com/opstalk/agent/rag/MarkdownSections.java) | class | `## ` 제목 단위로 나누고, 본문 앞에 문서·절 제목을 붙임(짧은 절도 검색되게) |
| [`PolicySeeder`](../../../agent-service/src/main/java/com/opstalk/agent/rag/PolicySeeder.java) | Component | 기동 시 정책 문서가 없으면 `classpath:policies/*.md` 를 적재. 전부 넣거나 하나도 안 넣음 |
| [`PolicyDocument`](../../../agent-service/src/main/java/com/opstalk/agent/rag/PolicyDocument.java) | Entity | 정책 문서 원본(목록·재적재·삭제용). 조각은 `vector_store` 에 |
| [`PolicyDocumentRepository`](../../../agent-service/src/main/java/com/opstalk/agent/rag/PolicyDocumentRepository.java) | interface (JPA) | 문서 목록(`docId` 순) |
| [`EmbeddingUnavailableException`](../../../agent-service/src/main/java/com/opstalk/agent/rag/EmbeddingUnavailableException.java) | Exception | 임베딩 호출 실패 → 503 `LLM_UNAVAILABLE`. 롤백되어 기존 문서는 그대로 |
| [`PolicyNotFoundException`](../../../agent-service/src/main/java/com/opstalk/agent/rag/PolicyNotFoundException.java) | Exception | 없는 정책 문서 → 공통 404 `NOT_FOUND` |

## 10. `config/` 와 진입점

| 파일 | 종류 | 설명 |
|---|---|---|
| [`AgentProperties`](../../../agent-service/src/main/java/com/opstalk/agent/config/AgentProperties.java) | Properties | `agent.*`: LLM 에 다시 보내는 기록 수, 답변 스트림 최대 시간 |
| [`ActionProperties`](../../../agent-service/src/main/java/com/opstalk/agent/config/ActionProperties.java) | Properties | `agent.action.*`: 확인 가능 시간, 카드 최대 항목 수, 정리 주기, 실행 중 잔류 판단 시간 |
| [`FollowUpProperties`](../../../agent-service/src/main/java/com/opstalk/agent/config/FollowUpProperties.java) | Properties | `agent.follow-up.*`: 켜기, 안내 문장·정책 검색 시간 한도 |
| [`PolicyProperties`](../../../agent-service/src/main/java/com/opstalk/agent/config/PolicyProperties.java) | Properties | `agent.policy.*`: 시드 적재, 검색 조각 수, 유사도 하한 |
| [`ServicesProperties`](../../../agent-service/src/main/java/com/opstalk/agent/config/ServicesProperties.java) | Properties | `services.*`: 주문·재고 주소, 연결·응답 시간 제한 |
| [`ChatConfig`](../../../agent-service/src/main/java/com/opstalk/agent/config/ChatConfig.java) | Config | UTC `Clock` 빈 |
| [`SchedulingConfig`](../../../agent-service/src/main/java/com/opstalk/agent/config/SchedulingConfig.java) | Config | `@EnableScheduling` (확인 작업 정리) |
| [`AgentServiceApplication`](../../../agent-service/src/main/java/com/opstalk/agent/AgentServiceApplication.java) | class | Spring Boot 진입점. `@ConfigurationPropertiesScan` 으로 위 설정 값 등록 |

설정 기본값은 [에이전트 안내서](../services/agent.md) 와 `application.yml` 에 있습니다.

## 더 보기

[에이전트 안내서](../services/agent.md) · [패키지 안내서](README.md) · [08 에이전트 AI](../../08-agent-ai.md) · [06 6장 API](../../06-api-spec.md)
