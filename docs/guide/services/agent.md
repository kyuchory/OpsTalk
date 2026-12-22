# 에이전트 서비스 (agent-service)

> 에이전트 서비스의 흐름과 규칙을 정리한 문서이다. 에이전트 서비스는 운영자의 말을 받아 **조회해서 답하고, 바꾸는 일은 확인 카드로 제안**한다. LLM(OpenAI)은 도구를 골라 부르고 문장을 쓸 뿐이고, 데이터를 바꾸는 호출은 운영자가 [예]를 누른 뒤 이 서비스의 코드가 한다.
>
> 포트 8084 · 스키마 `agent_svc` (+ `readmodel` 읽기) · 담당 신규철 · 기준 2026-12-17 develop (코드를 읽고 정리했다)

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 질문 하나는 어떻게 답이 되는가? | 질문 저장 → LLM 스트리밍과 도구 호출 반복 → 답 저장 → `done` 순서이다 | 3장 |
| AI 가 데이터를 직접 바꾸는가? | 아니다. 제안 도구는 카드만 만들고, 운영자가 [예]를 눌러야 코드가 실행한다 | 3장, 4장 |
| [예]를 두 번 누르거나 서버가 실행 중에 죽으면 어떻게 되는가? | 두 번째 클릭은 409 이고, 남은 카드는 10분 뒤 같은 멱등 키로 다시 실행해 마무리한다 | 4장 |
| 입고 뒤 재처리 카드는 어디서 나오는가? | 코드가 주문을 고르고, LLM 은 안내 문장만 쓴다 | 5장 |

### 핵심 규칙

**1. AI 는 제안하고 사람이 확인한다.**

시스템 프롬프트(`resources/prompts/system-prompt.txt`)도 "숫자는 도구로 조회한 값만", "바꾸는 일은 `propose_*` 로만"을 첫 원칙으로 둔다 ([ADR-0010](../../adr/0010-ai-proposes-human-confirms.md)).

**2. 제안할 때 원본을 다시 조회하고, 실행할 때 각 서비스가 다시 검사한다.**

readModel 은 늦을 수 있고, 제안 뒤에 상태가 바뀔 수 있기 때문이다.

**3. 다른 서비스를 부르는 동안 DB 트랜잭션을 열어 두지 않는다.**

서비스가 느리면 잠금도 그만큼 오래 잡혀 다른 요청이 줄줄이 기다린다. 그래서 확인을 3단계로 나눈다.

### 전체 그림

경로는 세 가지이다.

```
[질문]       ConversationController ─▶ ChatOrchestrator ─▶ ChatModel.stream ⇄ @Tool 메서드 ─▶ SSE (token·tool·action·done)
[카드 확인]  ActionController ─▶ ActionService (선점 ─▶ 실행 ─▶ 기록) ─▶ 주문·재고 쓰기 API
[후속 제안]  입고 카드 확인 뒤 ─▶ FollowUpProposer ─▶ ProposalService ─▶ 재처리 카드
```

> 이 서비스는 Kafka 를 쓰지 않는다. 다른 서비스와는 HTTP 로만 주고받는다.

## 1. 하는 일과 하지 않는 일

하는 일 5가지와 하지 않는 일 4가지이다.

| 하는 일 | 하지 않는 일 |
|---|---|
| 채팅: 대화 기록 + 질문을 LLM 에 스트리밍으로 보내고 답을 SSE 로 전달 | LLM 이 데이터를 직접 바꾸게 하기 (제안 도구는 카드만 만든다) |
| 도구 14개: 조회 8 · 정책 검색 1 · 제안 5 | 주문·재고 상태 판단 (실행할 때 각 서비스가 다시 검사한다) |
| 확인 카드: 확인·거절·실패 재시도, 만료, 끊긴 실행 마무리 | 이벤트 구독·발행 (Kafka 를 쓰지 않는다) |
| 입고 뒤 **후속 제안**(보류 주문 재처리 카드) | 재처리 순서를 LLM 이 정하기 (코드가 정책 순서로 고른다) |
| 정책 문서 RAG (pgvector), 대시보드용 readModel 조회 API | |

## 2. 코드 지도

> 모든 패키지와 파일의 설명과 패키지 그림은 [패키지 안내서 · agent](../packages/agent.md)에 있다.

처음 읽을 곳은 패키지 9개, 핵심 파일 ①–⑤ 이다. 순서대로 읽으면 채팅 → 도구 → 제안 → 확인 → 후속 제안이 이어진다.

경로 기준: `agent-service/src/main/java/com/opstalk/agent/`

| 순서 | 패키지 | 핵심 파일 | 요점 |
|---|---|---|---|
| ① | `chat` | [ChatOrchestrator.java](../../../agent-service/src/main/java/com/opstalk/agent/chat/ChatOrchestrator.java) | 채팅 한 바퀴. `begin`(질문 저장) → `stream`(LLM 스트리밍) → 저장 + `done` |
| | `chat` | `SseChatStreamSink.java`, `ChatStreamSink.java` | 토큰·도구·카드·done·error 를 SSE 로. 화면이 끊겨도 답 생성과 저장은 계속된다 |
| ② | `tools` | `StockTools`, `OrderTools`, `PolicyTools`, `ProposalTools` | LLM 이 부르는 `@Tool` 메서드. 공통 처리는 `ToolCalls.run` |
| ③ | `action` | [ProposalService.java](../../../agent-service/src/main/java/com/opstalk/agent/action/ProposalService.java) | 제안 → 원본 다시 조회해 대상 거르기 → 경고 계산 → 카드 저장 |
| ④ | `action` | [ActionService.java](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionService.java) | 확인 3단계(선점 → 실행 → 기록), 거절, 실패 재시도 |
| | `action` | [ActionExecutor.java](../../../agent-service/src/main/java/com/opstalk/agent/action/ActionExecutor.java) | 항목마다 주문·재고 쓰기 API 호출 (트랜잭션 밖) |
| ⑤ | `action` | [FollowUpProposer.java](../../../agent-service/src/main/java/com/opstalk/agent/action/FollowUpProposer.java) | 입고 뒤 재처리 카드. 주문은 코드가 고르고 문장만 LLM(`FollowUpWriter`) |
| | `action` | `PendingAction.java`, `PendingActionScheduler.java` | 카드 엔티티(`@Version`), 1분마다 만료·끊긴 실행 정리 |
| | `client` | `OrderClient`, `StockClient`, `ClientConfig` | RestClient. `X-Trace-Id`·`X-Operator-Id`·멱등 키를 넘긴다 |
| | `readmodel` | `ReadModelQueries.java` | `readmodel` 스키마 SELECT (보류 주문, 재고 현황, 요약) |
| | `rag` | `PolicyIngestor`, `PolicySeeder`, `MarkdownSections` | 정책 문서 → 섹션 분할 → 임베딩 → `vector_store` |
| | `conversation` | `ConversationService.java` | 대화·메시지 저장. 남의 대화는 404 |
| | `api` | `ConversationController`, `ActionController`, `PolicyController`, `ViewController` | 6장 |

## 3. 채팅 한 바퀴

단계는 11개이다. 03–08 은 Spring AI 안에서 도는 도구 호출 반복이다.

![채팅 한 바퀴와 도구 호출](../../diagrams/agent-chat-sequence.png)

| 단계 | 코드 | 요점 |
|---|---|---|
| 01 | `ConversationController.send` → `ChatOrchestrator.begin` | 요청 스레드에서 대화 주인 확인, 질문 저장. 같은 `clientMessageId` 면 409 (LLM 을 다시 부르지 않는다) |
| 02 | `ChatOrchestrator.stream` | 시스템 프롬프트 + 최근 기록 20개 + 질문 + 도구 14개를 `ChatModel.stream` 으로 보낸다 |
| 03–08 | Spring AI 의 도구 호출 반복 | 모델이 도구를 요청하면 Spring AI 가 `@Tool` 메서드를 실행하고 결과를 모델에 돌려준다 |
| 05 | `ToolCalls.run` | 화면에 `tool` start/end ("재고 조회 중…"). 도구는 다른 스레드에서 돌아서 traceId 를 다시 연다 |
| 09–10 | `subscribe(response → …)` | 글자가 있는 조각만 `token` 으로 보낸다. 도구 뒤 답은 새 문단으로 시작한다 |
| 11 | `complete` | 답 저장(마지막 카드 ID 포함) 후 `done(messageId)` |

**답이 비었거나 LLM 오류면 질문을 지우고 `error(LLM_UNAVAILABLE)` 를 보낸다.** 그래서 화면이 같은 ID 로 다시 보낼 수 있다.

**`ChatClient` 가 아니라 `ChatModel` 을 직접 쓴다.** `ChatClient` 는 응답을 다른 스레드로 넘기는데, 그사이 도구가 실행돼 "도구 앞에서 한 말"보다 도구 알림이 먼저 화면에 나갔다. `ChatModel` 은 같은 스레드에서 순서를 지킨다 ([ADR-0022](../../adr/0022-chatmodel-streaming.md)).

**도구가 실패해도 대화는 이어진다.** 서비스·DB·임베딩 오류는 예외 대신 `ToolResults.Failure` 값으로 모델에 돌려주고, 모델이 "지금은 확인할 수 없다"고 답한다.

### 도구

도구는 14개이고, 종류는 3가지이다.

| 종류 | 도구 | 데이터 |
|---|---|---|
| 조회 | `get_stock`, `get_order` | **원본** (재고·주문 서비스 API). `get_stock` 은 그 품목의 보류 주문 수도 readModel 에서 덧붙인다 |
| 조회 | `list_stock`, `search_orders`, `find_stock_short_orders`, `summarize_stock_short` | readModel (몇 초 늦을 수 있다) |
| 조회 | `search_products`, `find_customer` | 재고·주문 서비스 검색 API |
| 정책 | `search_policy` | 임베딩 + 글자 일치 하이브리드 검색 후 LLM 이 다시 고른다 (최대 4개). 답 끝에 출처를 단다 ([ai-eval.md](../../ai-eval.md) 4장) |
| 제안 | `propose_order`, `propose_receive`, `propose_retry`, `propose_ship`, `propose_cancel` | 실행하지 않고 **카드만** 만들어 `action` 이벤트로 화면에 보낸다 |

## 4. 확인 카드

카드 1장은 `pending_action` 1행과 항목(`pending_action_item`) N개이다. 상태는 7개이다.

```
PROPOSED ─확인→ EXECUTING ─결과→ DONE | PARTIAL | FAILED
         ─거절→ REJECTED          PARTIAL·FAILED ─실패 재시도→ EXECUTING
         ─5분→  EXPIRED
```

위 그림에 없는 전이는 일어나지 않는다. 상태 원본은 [03 3장](../../03-domain-state.md)이다.

### 4.1 제안할 때 (`ProposalService`)

**LLM 이 말한 값을 믿지 않고 원본을 다시 조회해 걸러 낸다.** 원본 조회는 트랜잭션 밖에서 하고, 저장만 짧게 한다.

| 카드 종류 | 담는 주문 |
|---|---|
| 재처리 | `STOCK_SHORT` 인 주문만 |
| 출고 | `CONFIRMED` 만 |
| 취소 | 출고 전만 |

| 경우 | 처리 |
|---|---|
| 거래처 이름이 여러 곳에 맞음 | 카드를 만들지 않고 후보를 돌려준다 |
| 재처리 | 가용 재고를 순서대로 빼 보며 모자라는 항목에 경고를 단다 |

### 4.2 확인할 때

단계는 10개이고, 트랜잭션은 세 개로 나뉜다.

![확인 카드 실행과 후속 제안](../../diagrams/agent-action-sequence.png)

| 단계 | 코드 | 요점 |
|---|---|---|
| 01 | `ActionController.confirm` (멱등 키 `confirm:{actionId}`) | 바깥에 `IdempotencyExecutor` 트랜잭션 |
| 02 | `ActionService.claim` → `PendingAction.startExecution` | **새 트랜잭션**(REQUIRES_NEW)으로 `PROPOSED` → `EXECUTING` 커밋 |
| 03–04 | `ActionExecutor.execute` | **트랜잭션 밖**에서 항목마다 쓰기 API. 멱등 키 `actionId:itemNo`. 한 항목이 실패해도 나머지는 계속한다 |
| 05 | `PendingAction.finish` (새 트랜잭션) | 항목 결과 + `DONE` · `PARTIAL` · `FAILED` |
| 06–09 | `FollowUpProposer.propose` | 입고(`RECEIVE`)였을 때만. 5장 |
| 10 | 응답 | 카드 결과 + `followUp`(있으면) |

02 단계에서 409 가 나는 경우는 두 가지이다.

| 경우 | 처리 |
|---|---|
| `@Version` 충돌 (두 번째 클릭) | 409 |
| 확인 시간이 지남 | `EXPIRED` 로 커밋하고 409 |

**실행 중에 서버가 죽어 `EXECUTING` 으로 남은 카드는 10분 뒤 스케줄러가 같은 멱등 키로 다시 실행해 마무리한다.** 이미 처리된 항목은 서비스가 처음 응답을 그대로 돌려준다 ([07 5장](../../07-concurrency-idempotency.md), [ADR-0014](../../adr/0014-idempotency-key-everywhere.md)).

**실패 재시도는 실패한 항목만 같은 키로 다시 부른다.**

> 주문 작업의 최종 결과(확정·보류)는 Saga 가 끝나야 정해진다. 그래서 화면이 알림으로 받아 카드에 붙인다 ([frontend.md 3장](frontend.md#3-확인-카드와-결과-알림)).

## 5. 후속 제안 (입고 → 재처리 카드)

대표 장면의 "50개 들어왔어 → [예] → 바로 재처리 카드"가 여기서 나온다. 단계는 6개이다.

```
① readModel 에서 그 품목의 STOCK_SHORT 주문을 정책 순서(우선 거래처 → 접수 순)로 조회
② 정책 검색("재고 부족 주문 재처리 우선순위") → 카드 근거. 3초를 넘기면 근거 없이 진행
③ 재고 서비스의 지금 가용 재고 안에서 순서대로 담는다. 전량을 채울 수 없는 주문은 건너뛴다 (부분 처리 없음)
④ ProposalService.proposeRetry 로 카드 저장 (원본 상태 다시 확인)
⑤ FollowUpWriter 가 LLM 으로 안내 문장 작성. 5초를 넘기거나 실패하면 정해 둔 문장
⑥ 대화에 시스템 이벤트 + 안내(카드) 저장 → 새로고침해도 남는다
```

**주문은 코드가 고르고 LLM 은 문장만 쓴다.** LLM 이 주문 번호·수량을 고르면 틀릴 수 있고, 도구 호출 반복만큼 확인 응답이 늦어지기 때문이다 ([ADR-0023](../../adr/0023-follow-up-selected-by-code.md)).

**어떤 단계가 실패해도 입고 확인은 성공으로 돌려준다.** 입고는 이미 끝났기 때문이다.

## 6. 주고받는 것

API 7줄과 이 서비스가 부르는 곳 5곳이다.

### API (Gateway 경유 `/api/agent/**`)

| 메서드 | 경로 | 비고 |
|---|---|---|
| POST · GET | `/agent/conversations` | 새 대화, 내 대화 목록 |
| GET | `/agent/conversations/{id}/messages` | 기록 (카드는 최신 상태로 붙는다) |
| POST | `/agent/conversations/{id}/messages` | 질문 → **SSE 응답** (`token` · `tool` · `action` · `done` · `error`) |
| GET | `/agent/actions/{id}` | 카드 최신 상태 |
| POST 🔑 | `/agent/actions/{id}/confirm` · `/reject` · `/retry-failed` | 본문 `selectedItemNos` (confirm) |
| GET · PUT 🔑 · DELETE | `/agent/policies[/{docId}]` | 정책 문서. 저장하면 다시 임베딩한다 |
| GET | `/agent/views/{stocks, orders, stock-short-summary}` | 대시보드용 readModel 조회 |

> 전체 명세와 SSE 이벤트 형식의 원본은 [06 6장](../../06-api-spec.md)이다.

### 이 서비스가 부르는 곳

| 대상 | 언제 |
|---|---|
| OpenAI 채팅 (`gpt-4.1-mini`, temperature 0.2) | 채팅, 후속 제안 문장, `search_policy` 재순위(검색 한 번에 1번, temperature 0) |
| OpenAI 임베딩 (`text-embedding-3-small`) | 정책 문서 적재, `search_policy` |
| 주문 서비스 | 조회 도구, 제안 검증, 실행(등록·재처리·출고·취소) |
| 재고 서비스 | 조회 도구, 제안 검증, 실행(입고), 후속 제안의 가용 재고 |
| `readmodel` 스키마 (SELECT 만) | 목록·보류 조회 도구, views API, 후속 제안 |

## 7. 지켜야 할 규칙

규칙 6개이다.

| 규칙 | 이유 | 어디서 |
|---|---|---|
| LLM 은 바꾸지 않고 제안만 | 잘못된 실행 방지 | 제안 도구는 카드 저장만, 실행은 `ActionService` |
| 제안 때 원본 재검증, 실행 때 서비스 재검사 | readModel 지연, 제안 뒤 상태 변화 | `ProposalService`, 각 서비스 상태 검사 |
| 다른 서비스를 부르는 동안 DB 트랜잭션을 열어 두지 않음 | 잠금이 길어진다 | 확인 3단계 |
| 실행 호출에는 항상 같은 멱등 키 `actionId:itemNo` | 재시도·복구가 두 번 실행하지 않게 한다 | `ExecutionPlan.keyOf` |
| 남의 대화·카드는 404 / 403 | 운영자별 분리 | `ConversationService`, `PendingAction.checkOwner` |
| API 키·프롬프트 전문은 로그에 남기지 않음 | 보안 | `ChatOrchestrator.fail` |

## 8. 설정 (`application.yml` 의 `agent.*`)

키 8줄이다.

| 키 | 기본값 | 뜻 |
|---|---|---|
| `history-limit` | 20 | LLM 에 다시 보내는 최근 메시지 수 |
| `chat-timeout` | `PT2M` | 답변 스트림 최대 시간 |
| `policy.top-k` · `similarity-threshold` | 4 · 0.35 | 정책 검색 조각 수, 임베딩 기준 |
| `policy.search-mode` · `rerank-timeout` | `HYBRID_RERANK` · `PT5S` | 정책 검색 방식, 재순위 LLM 한도 (넘으면 하이브리드) |
| `action.ttl` | `PT5M` | 카드를 확인할 수 있는 시간 |
| `action.max-items` | 50 | 카드 한 장의 최대 항목 |
| `action.stuck-after` | `PT10M` | 이보다 오래 `EXECUTING` 이면 다시 실행해 마무리 |
| `follow-up.message-timeout` · `policy-timeout` | `PT5S` · `PT3S` | 후속 제안 문장·정책 검색 한도 |

> OpenAI 키·주소는 `OPENAI_API_KEY`, `OPENAI_BASE_URL` 환경 변수로 넣는다 ([11](../../11-infra-local.md)).

## 9. 테스트 지도

테스트 클래스 8개이다. 경로는 `agent-service/src/test/java/com/opstalk/agent/`, 실행은 `./gradlew :agent-service:test` 이다. OpenAI 와 주문·재고 서비스는 가짜 서버(`FakeOpenAiApi`, `FakeServiceApi`)로 대신한다.

| 테스트 | 확인하는 것 |
|---|---|
| `ChatIntegrationTest` | 토큰 스트리밍과 저장, 모델 옵션, 최근 20개, 같은 clientMessageId 409, LLM 실패 시 error |
| `ReadToolsIntegrationTest` | 도구 14개 등록, 도구별 결과, 실패를 값으로 돌려줌, 도구 앞뒤 문단 나눔 |
| `ProposalToolsIntegrationTest` | 제안 대상 거르기, 경고, 거래처 후보, 카드가 화면과 답변에 연결됨 |
| `ActionIntegrationTest` | 확인·거절·만료, **동시에 두 번 확인하면 한 번만 실행**, PARTIAL 재시도 같은 키, 끊긴 실행 마무리 |
| `FollowUpIntegrationTest` · `FollowUpTimeoutTest` | 정책 순서·가용 안에서 카드, LLM·정책 검색이 늦거나 실패해도 확인 성공 |
| `PolicyRagIntegrationTest` | 시드 5개 적재, 검색 순위, 다시 올리면 조각 교체, 임베딩 실패 시 그대로 |
| `ActionCardContractTest` | 카드 JSON 필드가 06 문서와 같음 |

## 10. 고칠 때 어디를 보나

하고 싶은 일 4가지이다.

| 하고 싶은 일 | 손댈 곳 |
|---|---|
| 조회 도구 추가 | `tools/*Tools` 에 `@Tool` 메서드 + `ToolCalls.run` 으로 감싸기, 08 문서 도구 표 |
| 새 작업 종류(카드) 추가 | `ActionType`, `ProposalService`, `ActionExecutor` 의 서비스 호출, 06 문서 |
| AI 말투·원칙 | `resources/prompts/system-prompt.txt` |
| 정책 문서 | 화면 `/policies` 에서 편집하거나 `resources/policies/*.md` (DB 가 비었을 때만 시드) |

## 더 보기

[08 에이전트 AI 명세](../../08-agent-ai.md) · [06 6장 API](../../06-api-spec.md) · [03 3장 확인 작업 상태](../../03-domain-state.md) · [ADR-0011](../../adr/0011-openai-for-chat-and-embedding.md) · [ADR-0012](../../adr/0012-pgvector-rag.md) · [프론트](frontend.md) · [readModel](readmodel.md) · [전체 안내서](../README.md)
