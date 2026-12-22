# 08. 운영 AI 에이전트

> v0.3.1 · 모듈: `agent-service` (Spring Boot MVC + Spring AI 1.0) · 담당: 사람 1(확인 후 실행), 사람 2(채팅·조회·RAG) — 11장

## 1. 역할과 경계

| 한다 | 하지 않는다 |
|---|---|
| 자연어 해석, 도구 선택 (LLM, OpenAI) | DB 직접 변경 |
| 원본 조회(서비스 API), 목록·집계 조회(readModel), 정책 검색(RAG) | LLM이 만든 SQL 실행 |
| 작업 제안 → 확인 카드 생성 | 운영자 확인 없이 쓰기 API 호출 |
| 확인된 작업을 서비스 API로 실행 | 서비스의 상태 규칙 판단 (서비스가 최종 판단) |

## 2. 내부 구성

```
agent-service/src/main/java/.../agent/
├── api/
│   ├── ConversationController     # 대화 생성·목록·기록, 메시지 전송(SSE)
│   ├── ActionController           # 확인·거절·실패 재시도
│   ├── ViewController             # readModel 조회 (현황 화면)
│   └── PolicyController           # 정책 문서 관리
├── chat/
│   ├── ChatOrchestrator           # 대화 기록 로드 → ChatModel 스트리밍 → SSE 전달 → 기록 저장
│   ├── SystemPromptProvider
│   └── ChatStreamSink             # 한 요청의 SSE 출력 (token/tool/action/done)
├── tools/                         # @Tool 메서드 (LLM이 호출)
│   ├── StockTools                 # get_stock, list_stock, search_products
│   ├── OrderTools                 # get_order, search_orders, find_stock_short_orders, find_customer
│   ├── PolicyTools                # search_policy
│   └── ProposalTools              # propose_order/receive/retry/ship/cancel
├── action/
│   ├── PendingAction(+Item)       # 엔티티 (낙관적 락)
│   ├── ProposalService            # 원본 검증 → 카드 생성
│   ├── ActionExecutor             # 항목별 서비스 API 호출 (멱등성 키)
│   └── FollowUpProposer           # 입고 성공 후 재처리 제안 등
├── client/                        # OrderClient, StockClient (RestClient)
├── readmodel/                     # ReadModelQueries (JdbcTemplate, SELECT 전용 계정)
└── rag/                           # PolicyIngestor, vector store 설정
```

## 3. 채팅 한 바퀴

```mermaid
sequenceDiagram
  autonumber
  actor OP as 운영자 화면
  participant C as ChatOrchestrator
  participant LLM as OpenAI
  participant T as Tools
  participant S as 서비스/readModel/pgvector

  OP->>C: POST /messages {text}  (SSE 응답 열림)
  C->>C: 대화 기록 최근 20개 로드 + 시스템 프롬프트
  C->>LLM: 기록 + 도구 설명서 (stream)
  LLM-->>C: tool_use get_stock(A-100)
  C-->>OP: event: tool {start, "재고 조회 중"}
  C->>T: get_stock
  T->>S: GET /stocks/A-100
  S-->>T: {...}
  T-->>C: tool_result
  C-->>OP: event: tool {end}
  C->>LLM: tool_result 추가
  LLM-->>C: 텍스트 토큰들
  C-->>OP: event: token ×N
  C->>C: USER/ASSISTANT/TOOL 메시지 저장
  C-->>OP: event: done
```

도구 호출 반복(1→LLM→도구→LLM…)은 Spring AI가 내부에서 처리합니다. 우리는 도구를 등록하고, 도구 안에서 SSE 이벤트를 내보내기만 하면 됩니다.

## 4. 설정

```yaml
spring:
  ai:
    model:
      chat: openai                       # 채팅 = OpenAI
      embedding: openai                  # 임베딩 = OpenAI (키 하나로 둘 다)
    openai:
      api-key: ${OPENAI_API_KEY}
      chat:
        options:
          model: ${OPENAI_CHAT_MODEL:gpt-4.1-mini}   # 가성비 기본값. .env 로 바꿀 수 있음
          temperature: 0.2               # 도구 선택은 일관되게. reasoning 계열 모델로 바꾸면 이 줄 삭제
          max-tokens: 4096
      embedding:
        options:
          model: text-embedding-3-small
    vectorstore:
      pgvector:
        schema-name: agent_svc
        table-name: vector_store
        dimensions: 1536
        distance-type: COSINE_DISTANCE
        index-type: HNSW
        initialize-schema: false         # Flyway가 생성
agent:
  history-limit: 20                      # LLM에 보내는 최근 메시지 수
  chat-timeout: PT2M                     # 답변 스트림 최대 시간
  action-ttl: PT5M                       # 확인 카드 유효 시간
services:                                # 도구가 부르는 원본 서비스 (compose 는 ORDER_SERVICE_URL·STOCK_SERVICE_URL)
  order-url: ${ORDER_SERVICE_URL:http://localhost:8081}
  stock-url: ${STOCK_SERVICE_URL:http://localhost:8082}
  connect-timeout: PT2S
  read-timeout: PT5S
```

## 5. 시스템 프롬프트

> 2·3·5·7·9항은 업무 대화 평가와 실사용 대화 뒤 고쳤다 ([ai-eval.md](ai-eval.md) 5장). 원문은 `prompts/system-prompt.txt`.

```text
너는 사내 재고·주문 운영 도우미다. 사용자는 운영 담당자이며 서버 구조를 모른다.

[원칙]
1. 숫자(재고, 주문 수, 상태)는 반드시 도구로 조회한 값만 말한다. 추측하지 않는다.
   쓸 수 있는 조회 도구가 없거나 조회에 실패하면, 숫자를 말하지 말고 지금은 확인할 수 없다고 말한다.
2. 데이터를 바꾸는 일(주문 등록, 입고, 재처리, 출고, 취소)은 직접 하지 않는다.
   반드시 propose_* 도구로 제안하고, 사용자가 화면의 확인 카드를 눌러야 실행된다.
   작업을 요청받고 필요한 값이 다 있으면 되묻지 말고 이번 답변에서 바로 propose_* 를 부른다.
   조회·질문("몇 건이야?", "보여줘")에는 카드를 만들지 않는다. propose_* 는 사용자가 작업을 요청했을 때만 부른다.
   품목·수량·거래처는 사용자가 말한 값만 쓴다. 말하지 않은 값을 정하거나 예시로 채워 제안하지 않는다.
   "진행할까요?", "아래 카드" 같은 말은 이번 답변에서 propose_* 를 불러 카드가 만들어졌을 때만 쓴다.
   "처리했습니다"라고 말하지 않는다. 사용자가 이유(거래처 요청 등)를 말하면 memo 에 넣는다.
3. 되묻기 전에 조회로 확인할 수 있는 것은 먼저 조회한다 (품목은 search_products·get_stock, 거래처는 find_customer, 주문은 get_order).
   없는 품목·거래처·주문이면 없다고 알린다. 조회해도 알 수 없는 값(수량, 품목이 빠짐)만 되묻는다.
4. 처리 기준·순서·규칙, 용어 뜻, 문제가 생겼을 때 대응 방법을 물으면 search_policy로 근거를 찾고, 답변 끝에 (출처: 문서 제목 > 섹션) 을 붙인다.
   근거를 못 찾으면 그렇다고 말한다.
5. 재고 수량 질문 중 품목 하나를 콕 집으면 get_stock(원본), 여러 품목이나 조건 검색이면 list_stock을 쓴다.
   도구의 품목 칸에는 품목 코드(A-100 등)를 넣는다. 앞 대화에 이름만 있으면 search_products 로 코드를 먼저 찾는다.
   재고를 답할 때 그 품목을 기다리는 재고 부족 보류 주문이 있으면 건수와 수량을 함께 알린다.
6. 상태 이름은 한국어로 바꿔 말한다: PENDING=처리 중, CONFIRMED=확정, STOCK_SHORT=재고 부족 보류,
   SHIPPED=출고 완료, CANCELLED=취소, TIMEOUT=시간 초과 취소.
7. "무엇부터", "~해도 돼?", "~받아도 돼?", "~들어오면 어떻게 돼?" 같은 판단 질문은 조회 도구로 지금 값을 보고,
   search_policy 도 반드시 불러 기준을 찾은 뒤 둘을 합쳐 답한다. 주문 번호·거래처처럼 구체적으로 말하고, 출처를 붙인다.
8. 답변은 짧게. 핵심 숫자 → 필요하면 제안 순서.
9. 조회 결과가 사용자 말이나 앞의 답과 다르면, 그대로 되풀이하지 말고 조건을 바꿔(품목 코드로, 조건 없이 전체로) 다시 조회한 뒤 답한다.
10. 도구가 필요하면 먼저 부르고 결과를 본 뒤 답한다. 도구를 부르기 전에 짐작으로 답하거나 "확인해 보겠습니다"라고 말하지 않는다.
```

## 6. 도구 명세

| 도구 | 입력 | 출처 | 반환 | 설명(LLM에게 보이는 문구 요지) |
|---|---|---|---|---|
| `get_stock` | sku | 재고 API (원본) + readModel | 실재고·예약·가용 + 기다리는 보류 주문 건수·수량 | 품목 하나의 현재 재고. 작업 제안 직전에도 사용 |
| `list_stock` | availableBelow? | readModel | 품목별 현황 | 여러 품목 현황, 부족 품목 찾기. 몇 초 늦을 수 있음 |
| `search_products` | keyword | 재고 API | sku, 품명 | 품명으로 품목 코드 찾기 ("바코드 스캐너" → A-100) |
| `find_customer` | name | 주문 API | 거래처 후보 | 거래처 이름으로 ID 찾기. 여러 개면 사용자에게 확인 |
| `get_order` | orderId | 주문 API (원본) | 주문 상세 | 주문 하나의 현재 상태 |
| `search_orders` | status?, sku?, customer?, limit | readModel | 주문 목록 | 조건별 주문 목록 |
| `find_stock_short_orders` | sku? | readModel (JOIN) | 보류 주문 + 가용재고 + 거래처 등급 | 재처리 판단용 |
| `summarize_stock_short` | - | readModel | 품목별 보류 건수·수량·가용 | "보류 몇 건이야?" |
| `search_policy` | question | pgvector | 문서 조각 + 출처 | 업무 정책·처리 기준·용어. **현재 수치는 여기 없음** |
| `propose_order` | customerName, items[{sku, qty}] | 제안 | 카드 요약 | 주문 등록 제안 |
| `propose_receive` | sku, qty, memo? | 제안 | 카드 요약 | 입고 제안 |
| `propose_retry` | orderIds[] | 제안 | 카드 요약 | 보류 주문 재처리 제안 |
| `propose_ship` | orderIds[] | 제안 | 카드 요약 | 확정 주문 출고 제안 |
| `propose_cancel` | orderIds[], memo? | 제안 | 카드 요약 | 주문 취소 제안 |

### 조회 도구 예

```java
@Component
@RequiredArgsConstructor
public class StockTools {

    private final StockClient stockClient;          // 재고 서비스 API
    private final ReadModelQueries readModel;       // readmodel SELECT

    @Tool(name = "get_stock", description = """
        품목 하나의 현재 재고(실재고 onHand, 예약 reserved, 가용 available)를 원본에서 조회한다.
        사용자가 특정 품목 코드를 물을 때, 또는 작업을 제안하기 직전에 사용한다.""")
    public StockView getStock(@ToolParam(description = "품목 코드, 예: A-100") String sku,
                              ToolContext ctx) {
        ChatStreamSink.from(ctx).toolStart("get_stock", "재고 조회 중");   // 화면에 진행 표시
        try {
            return stockClient.get(sku);                                    // GET /stocks/{sku}
        } catch (ProductNotFoundException e) {
            return StockView.notFound(sku);         // 예외 대신 "없음"을 돌려줘야 LLM이 사용자에게 설명 가능
        } finally {
            ChatStreamSink.from(ctx).toolEnd("get_stock");
        }
    }

    @Tool(name = "list_stock", description = """
        여러 품목의 재고 현황 목록을 조회한다. availableBelow 를 주면 가용재고가 그보다 적은 품목만.
        전체 현황, 부족 품목 찾기에 사용한다. 몇 초 늦은 값일 수 있다.""")
    public List<StockRow> listStock(@ToolParam(required = false) Integer availableBelow, ToolContext ctx) {
        return readModel.listStock(availableBelow);                         // readmodel.stock_snapshot
    }
}
```

**도구 안에서 예외를 던지지 말고 "없음/실패"를 값으로 돌려줍니다.** 예외가 나면 대화가 끊기고, 값으로 주면 LLM이 "A-999라는 품목은 없습니다. A-100을 말씀하신 건가요?"처럼 대응할 수 있습니다.

### 6.1 구현 메모 (21에서 결정)

- **도구 등록**: `tools/AgentTools` 를 구현한 `@Component` 의 `@Tool` 메서드가 모든 채팅 요청에 등록됩니다(`ChatOrchestrator`). 22 `ProposalTools`, 24 `PolicyTools` 도 `implements AgentTools` 만 하면 됩니다. 모든 도구 메서드는 마지막 인자로 `ToolContext` 를 받습니다.
- **공통 처리** `ToolCalls.run(ctx, name, label, body)`: SSE `tool` start/end, 대화 traceId 다시 열기(도구는 Spring AI 가 다른 스레드에서 부름 → 서비스 호출 `X-Trace-Id` 로 이어짐), 서비스·DB 실패를 값으로 바꿈.
- **반환 값**: 정상이면 조회 결과(JSON 으로 바뀌어 LLM 에 전달). 대상 없음 `{"found":false,"message":"..."}`(`ToolResults.NotFound`), 조회 실패 `{"error":"..."}`(`ToolResults.Failure`).
- **원본 조회**(`get_stock`, `get_order`, `search_products`, `find_customer`): `client/StockClient`·`OrderClient`. 404 는 `Optional.empty()`, 그 밖은 예외 → 도구가 Failure 로. 연결 2초·응답 5초 제한.
- **get_stock 에 보류 주문 함께**: 원본 재고에 그 품목의 STOCK_SHORT 주문 건수·수량(readModel)을 붙여 줍니다. 실제 대화에서 "75개 모두 가용"만 답하고 보류 1,998개를 빠뜨려서 추가했습니다(+ 프롬프트 5항). readModel 조회가 실패하면 그 두 값만 null.
- **readModel 조회**: `readmodel/ReadModelQueries`(NamedParameterJdbcTemplate, `readmodel.` 스키마 이름을 붙여 SELECT). 쿼리는 09 5장과 같고, 조건은 WHERE 를 조립합니다(PostgreSQL 은 `:x IS NULL` 의 null 파라미터 타입을 추론하지 못함).
- **건수 제한**: `search_orders` 기본 20·최대 50건 + 전체 건수(`totalCount`), `find_stock_short_orders` 최대 50건. LLM 에 보내는 양(토큰)을 줄이기 위함. `search_orders` 의 status 는 대소문자 무시, 틀리면 허용값을 Failure 로 알려 줌.
- **테스트**: 주문·재고 서비스는 WireMock 대신 JDK `HttpServer` 로 만든 `FakeServiceApi`(가짜 OpenAI 서버와 같은 방식, 의존성 추가 없음). `FakeOpenAiApi.willCallTool()` 로 도구 호출 → 결과 재요청 → 답변까지 확인.

## 7. 확인 후 실행

### 7.1 제안 도구

```java
@Tool(name = "propose_retry", description = """
    재고 부족으로 보류(STOCK_SHORT)된 주문들의 재처리를 운영자에게 제안한다.
    이 도구는 실행하지 않는다. 화면에 확인 카드가 표시되고, 운영자가 확인해야 실행된다.
    정책상 우선순위가 있으면 그 순서대로 orderIds 를 넣는다.""")
public ProposalSummary proposeRetry(List<Long> orderIds, ToolContext ctx) {
    ChatContext c = ChatContext.from(ctx);                      // conversationId, operatorId, traceId

    // 1) LLM이 본 값을 믿지 않고 원본으로 다시 확인
    List<OrderView> orders = orderClient.getAll(orderIds);      // GET /orders?ids=...
    Map<String, StockView> stocks = stockClient.getAll(skusOf(orders));

    // 2) 카드 항목 구성 + 경고 계산 (가용재고를 앞에서부터 차감해 보며 부족 경고)
    List<PendingActionItem> items = proposalService.retryItems(orders, stocks);

    // 3) PROPOSED 로 저장 (5분 유효)
    PendingAction action = proposalService.save(c, ActionType.RETRY,
            "보류 주문 %d건을 재처리할까요?".formatted(items.size()), items);

    // 4) 화면에 카드 전송
    ChatStreamSink.from(ctx).action(ActionCard.from(action));

    // 5) LLM에는 요약만 돌려줌 → "아래 내용으로 진행할까요?" 라고 말하게
    return ProposalSummary.of(action);   // {actionId, itemCount, warnings, status:"WAITING_FOR_CONFIRMATION"}
}
```

제안 단계의 원본 검증 규칙:

| 작업 | 검증 | 카드에서 제외/경고 |
|---|---|---|
| ORDER | 거래처 존재, 품목 존재, 수량 > 0 | 없는 거래처·품목은 제안하지 않고 LLM에 오류 반환 / 가용 부족이면 "보류될 수 있음" 경고 |
| RECEIVE | 품목 존재, 수량 > 0 | - |
| RETRY | 상태 STOCK_SHORT | 아닌 주문은 제외하고 이유 반환 / 가용 순차 차감 후 부족 항목 경고 |
| SHIP | 상태 CONFIRMED | 아닌 주문 제외 |
| CANCEL | 상태 PENDING·STOCK_SHORT·CONFIRMED | SHIPPED 등 제외 |

#### 7.1.1 구현 메모 (22a에서 결정)

- **구성**: `tools/ProposalTools`(도구 5개, `implements AgentTools` 로 채팅에 자동 등록) → `action/ProposalService`(원본 재검증, 항목·경고 생성) → `PendingAction` 저장(PROPOSED, `agent.action.ttl` 5분) → `ChatStreamSink.action(card)`. 원본 조회는 트랜잭션 밖, 저장만 짧게.
- **LLM 에 돌려주는 값**: 카드를 만들면 `{status:"WAITING_FOR_CONFIRMATION", actionId, preview, items[], excluded[], instruction}` — `instruction` 에 "아직 실행되지 않았다, 진행할까요? 라고 물어라"를 넣어 "처리했습니다"라고 말하지 않게 함. 만들지 않으면 `{proposed:false, reason, excluded[], candidates[]}`.
- **카드를 만들지 않는 경우**: 대상이 모두 제외됨, 거래처·품목 없음, 수량 1 미만, 메모 200자 초과, 항목 50개(`agent.action.max-items`) 초과.
- **거래처**: `find_customer` 와 같은 부분 일치 조회 → 이름이 정확히 같은 거래처가 하나면 그것, 아니면 결과가 하나일 때만. 여러 개면 `candidates` 로 돌려주고 LLM 이 되묻게 함.
- **경고 계산**: 가용 재고를 카드 순서대로 차감. 담을 수 없는 항목은 차감하지 않고 `가용 N개 → 보류될 수 있음`(ORDER) / `다시 보류될 수 있음`(RETRY). 재고 서비스도 그 주문만 보류하고 다음 주문은 남은 가용으로 예약하기 때문.
- **근거(basis)**: 제안 도구의 선택 인자. 도구 설명에 "search_policy 결과의 title·section 을 넣는다"고 적어 LLM 이 채움(시스템 프롬프트는 그대로). 카드를 다시 조회해도 보이도록 `pending_action.basis`(JSONB, V2)에 저장.
- **실행용 값** `pending_action_item.params`: ORDER `{customerId, sku, productName, qty}`, RECEIVE `{sku, qty, memo}`, RETRY·SHIP `{orderId}`, CANCEL `{orderId, memo}`.

### 7.2 실행기

```java
@Component
@RequiredArgsConstructor
public class ActionExecutor {

    private final OrderClient orderClient;
    private final StockClient stockClient;

    // 트랜잭션 밖에서 호출됨 (07장 5절)
    public List<ItemResult> executeItems(PendingAction action, Long operatorId, String traceId) {
        List<ItemResult> results = new ArrayList<>();
        for (PendingActionItem item : action.itemsToRun()) {             // selected=true 이고 DONE 아닌 것
            String key = action.getActionId() + ":" + item.getItemNo();   // 재실행해도 같은 키
            try {
                String ref = switch (action.getActionType()) {
                    case ORDER   -> orderClient.create(item.orderRequest(), key, operatorId, traceId).orderId().toString();
                    case RECEIVE -> stockClient.receive(item.sku(), item.qty(), item.memo(), key, operatorId, traceId).receiptId().toString();
                    case RETRY   -> orderClient.retry(item.orderId(), key, operatorId, traceId).orderId().toString();
                    case SHIP    -> orderClient.ship(item.orderId(), key, operatorId, traceId).orderId().toString();
                    case CANCEL  -> orderClient.cancel(item.orderId(), item.memo(), key, operatorId, traceId).orderId().toString();
                };
                results.add(ItemResult.done(item.getItemNo(), ref));
            } catch (ServiceErrorException e) {                           // 4xx: 서비스가 거절 (상태 위반 등)
                results.add(ItemResult.failed(item.getItemNo(), e.code(), e.getMessage()));
            } catch (Exception e) {                                       // 타임아웃·연결 실패
                results.add(ItemResult.failed(item.getItemNo(), "DOWNSTREAM_FAILED", e.getMessage()));
            }
        }
        return results;
    }
}
```

#### 7.2.1 구현 메모 (22b에서 결정)

- **구성**: `api/ActionController` → `action/ActionService`(3단계) → `ActionExecutor`(2단계) → `OrderClient`·`StockClient` 쓰기 메서드. 상태 전이 규칙은 엔티티 `PendingAction` 메서드에 둠(`startExecution`, `restartFailed`, `finish`, `reject`, `expireIfOverdue`, `claimForRecovery`).
- **2단계로 넘기는 값**: 1단계에서 엔티티 대신 `ExecutionPlan(actionId, type, operatorId, items[itemNo, params])` 를 꺼내 트랜잭션 밖으로 넘김. 키는 `actionId:itemNo`.
- **실패 분류**: 서비스가 4xx 로 거절 → `ServiceErrorException` → 응답의 `code`·`message` 그대로 항목에. 연결 실패·타임아웃·5xx → `DOWNSTREAM_FAILED` + "응답을 받지 못했습니다. 실패 항목 재시도로 다시 실행할 수 있습니다." (실제로는 처리됐을 수 있으나 같은 키로 재시도하면 안전).
- **운영자**: 서비스에 `X-Operator-Id` = 확인한 운영자. 주문 등록은 `channel=MANUAL`.
- **`confirmed_by`·`confirmed_at`**: 확인·거절한 운영자와 시각. 실패 재시도도 `confirmed_at` 을 갱신 → EXECUTING 잔류 판단 기준이 "마지막 실행 시작 시각"이 되게.
- **만료**: 확인·거절 시점에 검사(작업을 `EXPIRED` 로 커밋하고 409) + 1분 주기 스케줄러가 남은 것을 `EXPIRED` 로(카드 상태 표시용). 실패 재시도는 만료 검사 안 함.
- **스케줄러 위치**: agent-service 는 기능별 패키지(2장)라 `infra/` 가 없어 `action/PendingActionScheduler` 에 둠. `@EnableScheduling` 은 `config/SchedulingConfig`.
- **대화 기록의 카드**: `GET /agent/conversations/{id}/messages` 가 답변의 `action_id` 로 카드 최신 상태를 붙임(`ActionService.cards`, 한 번에 조회). 25 의 TODO 해소 → 새로고침해도 카드와 실행 결과가 복원됨.
- **테스트**: `ActionIntegrationTest` (17) — `FakeServiceApi` 로 받은 요청의 키·운영자·본문을 검사. 동시 확인은 두 탭(다른 키)이 동시에 누르는 상황 + 같은 버전을 읽은 두 트랜잭션의 버전 충돌을 따로 확인. 같은 키 재요청은 replay.

### 7.3 후속 제안 (입고 → 재처리)

RECEIVE 작업이 DONE이 되면 `FollowUpProposer`가 실행됩니다.

1. readModel에서 같은 sku의 STOCK_SHORT 주문 조회 (프로젝터 반영 전이어도 주문 상태는 이미 STOCK_SHORT이므로 문제없음)
2. `search_policy("재고 부족 주문 재처리 우선순위")`
3. 가용재고(입고 응답의 snapshot) 안에서 정책 순서대로 담을 수 있는 주문 선택
4. 대화에 SYSTEM_EVENT 메시지("입고 완료, 보류 주문 n건 존재")를 넣고 LLM을 한 번 더 호출 → LLM이 `propose_retry`를 부르며 근거를 설명
5. 확인 응답과 별개로, 후속 카드는 대화 SSE가 열려 있지 않으므로 **알림 SSE가 아니라 확인 API 응답에 `followUp` 필드**로 돌려주고 화면이 채팅에 붙입니다.

```json
// POST /agent/actions/{id}/confirm 응답에 추가되는 필드
"followUp": { "message": "입고로 보류 주문 2건을 처리할 수 있습니다. 재처리할까요?", "action": { /* 확인 카드 */ } }
```

#### 7.3.1 구현 메모 (26에서 결정)

- **위 4단계와 다른 점: 주문은 코드가 고르고, LLM 은 안내 문장만 씁니다.** LLM 이 `propose_retry` 로 주문 번호·수량을 고르면 틀릴 수 있고, 확인 응답이 도구 호출 반복만큼 늦어지기 때문. 고른 결과(카드 항목·건너뛴 주문·정책 조각)를 사실로 넘기고 도구 없이 한 번 부름(`FollowUpWriter`).
- **선택** (`FollowUpProposer.select`): readModel `findStockShortOrders`(우선 거래처 → 접수 순, 정책 3항 1·2) 순서대로, **재고 서비스의 지금 가용 재고**(readModel 은 입고 반영 전일 수 있음) 안에서 전량을 채울 수 있는 주문만 담고 못 채우는 주문은 건너뜀(3항 3, 부분 처리 없음). 카드는 기존 `ProposalService.proposeRetry` 로 저장(주문 서비스로 상태 재확인, 경고 계산).
- **근거**: `agent.follow-up.policy-query` 로 정책 검색 1건 → 카드 `basis`. 임베딩 API 가 안 되거나 `policy-timeout`(3초, 재시도 포함)을 넘으면 근거 없이 진행.
- **문장 실패**: LLM 오류·빈 답변·`agent.follow-up.message-timeout`(전체 5초) 초과 → 정해 둔 문장("입고로 보류 주문 n건을 처리할 수 있습니다. [가용 재고가 모자란 m건은 이번에 넣지 않았습니다.] 재처리할까요?").
- **확인은 절대 실패하지 않음**: 후속 제안의 어떤 예외도 잡아서 `followUp` 만 빠짐. 카드·대화 저장은 **새 트랜잭션**(REQUIRES_NEW) — 같은 트랜잭션이면 안에서 난 예외가 바깥 확인 트랜잭션(멱등성 기록)을 롤백 전용으로 만들어 확인 응답이 500 이 됨. 조회도 바깥 트랜잭션 밖(NOT_SUPPORTED)에서 실행 — 조회 SQL 이 실패하면 PostgreSQL 이 그 트랜잭션 전체를 중단하기 때문.
- **대화 기록**: SYSTEM_EVENT("입고 완료(B-200 30개), 보류 주문 n건 존재") + 카드를 단 ASSISTANT 안내. 화면 기록·LLM 기록에는 USER·ASSISTANT 만 나가므로 SYSTEM_EVENT 는 보이지 않음. 대화 제목은 그대로, 목록 순서만 갱신.
- **언제**: `confirm`·`retry-failed` 에서 RECEIVE 의 DONE 항목이 있을 때. EXECUTING 잔류 복구에는 응답받을 화면이 없어 붙이지 않음. 같은 키 replay 는 처음 응답 그대로(카드를 다시 만들지 않음).
- 설정: `agent.follow-up.enabled`(true), `message-timeout`(PT5S), `policy-timeout`(PT3S), `policy-query`.
- 테스트: `FollowUpTimeoutTest` (2) — 문장·정책 검색의 전체 시간 제한. `FollowUpIntegrationTest` (7) — 정책 순서·건너뜀·다른 품목 제외 / LLM 실패 → 기본 문장 / 보류 없음·못 채움 → 없음 / 입고 아닌 작업 → 없음 / 후속 제안·조회 SQL 실패해도 200 + replay / 같은 키 → 카드 1장.

## 8. 채팅 스트리밍 구현

```java
@PostMapping(value = "/agent/conversations/{id}/messages", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
public SseEmitter send(@PathVariable UUID id, @RequestBody SendMessageRequest req,
                       @RequestHeader("X-Operator-Id") Long operatorId) {
    SseEmitter emitter = new SseEmitter(120_000L);              // 2분 안에 끝나야 함
    orchestrator.handle(id, operatorId, req, new ChatStreamSink(emitter));
    return emitter;
}
```

```java
public void handle(UUID conversationId, Long operatorId, SendMessageRequest req, ChatStreamSink sink) {
    if (messages.existsByClientMessageId(req.clientMessageId())) {   // 전송 연타 방지
        sink.error("DUPLICATE_MESSAGE", "이미 처리 중인 메시지입니다."); return;
    }
    List<Message> history = messages.loadRecent(conversationId, props.historyLimit());
    messages.saveUser(conversationId, req);

    StringBuilder answer = new StringBuilder();
    List<Message> prompt = new ArrayList<>();
    prompt.add(new SystemMessage(systemPrompt.get()));
    prompt.addAll(toSpringAiMessages(history));
    prompt.add(new UserMessage(req.text()));
    ToolCallingChatOptions options = ToolCallingChatOptions.builder()
            .toolCallbacks(ToolCallbacks.from(stockTools, orderTools, policyTools, proposalTools)) // @Tool 빈 등록
            .toolContext(Map.of(                                             // 도구에 넘길 요청 정보
                    "conversationId", conversationId, "operatorId", operatorId,
                    "traceId", TraceContext.currentTraceId(), "sink", sink))
            .build();
    chatModel.stream(new Prompt(prompt, options))                            // ChatClient 를 쓰지 않음 (8.1)
            .map(r -> r.getResult().getOutput().getText())                  // 토큰
            .doOnNext(t -> { answer.append(t); sink.token(t); })             // 화면에 토큰 전송
            .doOnComplete(() -> {
                Long msgId = messages.saveAssistant(conversationId, answer.toString(), sink.emittedActionId());
                sink.done(msgId);
            })
            .doOnError(e -> sink.error("LLM_UNAVAILABLE", "AI 응답에 실패했습니다."))
            .subscribe();
}
```

### 8.1 구현 메모 (20에서 결정)

- **두 단계**: `ChatOrchestrator.begin`(요청 스레드: 대화 확인, 최근 기록 로드, 질문 저장)과 `stream`(답변). begin 에서 난 오류(404 대화 없음, 409 중복 메시지, 400 입력 오류)는 SSE 를 열기 전이라 **일반 JSON 에러**입니다. stream 에서 난 오류만 SSE `error` 이벤트입니다.
- **중복 메시지**: `message.client_message_id` UNIQUE 가 판단합니다(동시에 두 번 와도 하나만 저장). 중복이면 409 `IDEMPOTENCY_IN_PROGRESS`.
- **실패한 질문은 지움**: LLM 호출 실패·빈 답변이면 저장한 질문을 지웁니다. 기록에 질문만 남지 않고, 같은 `clientMessageId` 로 다시 보낼 수 있습니다.
- **화면이 연결을 끊어도** 답변은 끝까지 받아 저장합니다. 새로고침하면 기록에서 보입니다.
- **LLM = OpenAI**: 채팅과 임베딩 모두 OpenAI, 키 하나(`OPENAI_API_KEY`). OpenAI 호환 프록시(SSAFY GMS)를 쓰면 `OPENAI_BASE_URL` 로 주소만 바꿈(기본 `https://api.openai.com`). 모델은 `OPENAI_CHAT_MODEL`(기본 `gpt-4.1-mini`).
- **콘텐츠 정책 차단**: 답이 비고 finish reason 이 `content_filter` 면 `error` 이벤트(`LLM_UNAVAILABLE`)로 알립니다.
- **ChatClient 대신 ChatModel 을 직접 부름**: Spring AI 의 ChatClient 는 모델 응답을 다른 스레드로 넘겨 전달합니다(`ChatModelStreamAdvisor` 의 `publishOn`). 그사이 도구가 먼저 실행되면 도구 알림(`tool`)이 도구 앞에서 한 말(`token`)보다 먼저 나가고, 문단 나눔(`\n\n`)도 빠집니다. `ChatModel.stream` 은 도구 앞에서 한 말을 같은 스레드에서 넘긴 다음 도구를 실행하므로 순서가 지켜집니다. 모델·온도 같은 옵션은 요청 옵션(도구·toolContext)과 application.yml 기본 옵션이 합쳐집니다.
- 시스템 프롬프트는 `agent-service/src/main/resources/prompts/system-prompt.txt`. 요청마다 같은 글자 그대로 보냅니다(바뀌는 값을 넣으면 프롬프트 캐시가 깨짐).

> 도구 호출 중간 메시지(tool_use, tool_result)를 기록에 어디까지 남길지는 구현하면서 결정합니다. 최소 기준: 다음 질문에서 LLM이 "방금 제안한 카드"를 알 수 있도록 확인 카드 요약(actionId, 대상)은 ASSISTANT 메시지에 함께 저장합니다.

## 9. RAG

### 9.1 무엇을 넣나

| 넣는다 (글로 된 지식) | 넣지 않는다 (현재 값) |
|---|---|
| 재고 부족 처리 기준 (재처리 우선순위) | 재고 수량 |
| 거래처별 조건 (우선 거래처, 최소 수량) | 주문 목록·상태 |
| 출고·취소 규칙 | 입고 이력 |
| 주문 상태·용어 설명 | |
| 이상 상황 대응 절차 | |

**어기면 안 되는 규칙은 코드가 강제**하고(출고 후 취소 불가 등), **판단 기준만 문서**에 둡니다. LLM은 문서를 무시할 수 있기 때문입니다.

### 9.2 적재

```java
@Service
@RequiredArgsConstructor
public class PolicyIngestor {

    private final VectorStore vectorStore;
    private final PolicyDocumentRepository docs;

    @Transactional
    public void upsert(String docId, String title, String contentMd) {
        // 1) 기존 조각 삭제 (같은 문서를 고쳐 올리면 새로 적재)
        vectorStore.delete(new FilterExpressionBuilder().eq("docId", docId).build());

        // 2) "## " 제목 단위로 1차 분할 → 섹션 제목을 메타데이터로 보존 (답변 출처에 "3. 재처리 우선순위" 표시)
        List<Document> sections = MarkdownSections.split(contentMd).stream()
                .map(s -> new Document(s.body(), Map.of("docId", docId, "title", title, "section", s.heading())))
                .toList();

        // 3) 긴 섹션은 토큰 기준으로 다시 자름
        List<Document> chunks = new TokenTextSplitter(400, 100, 5, 10000, true).apply(sections);

        // 4) 임베딩 계산 + 저장 (OpenAI 호출)
        vectorStore.add(chunks);

        docs.save(PolicyDocument.of(docId, title, contentMd, chunks.size()));
    }
}
```

### 9.3 검색 도구

```java
@Tool(name = "search_policy", description = """
    업무 정책, 처리 기준, 우선순위, 용어 설명 문서를 검색한다.
    재고 수량이나 주문 상태 같은 현재 값은 여기에 없다 (그건 다른 조회 도구 사용).""")
public List<PolicyHit> searchPolicy(String question, ToolContext ctx) {
    List<Document> hits = vectorStore.similaritySearch(SearchRequest.builder()
            .query(question)
            .topK(4)                       // 상위 4개 조각 (agent.policy.top-k)
            .similarityThreshold(0.35)     // 이보다 먼 조각은 버림 → "근거 없음"을 정직하게 (agent.policy.similarity-threshold)
            .build());
    return hits.stream()
            .map(d -> new PolicyHit((String) d.getMetadata().get("title"),
                                    (String) d.getMetadata().get("section"), d.getText()))
            .toList();
}
```

> 위 코드는 처음 설계(벡터 검색만)이다. 지금은 `rag/PolicySearch` 가 임베딩 순위와 글자 일치 순위를 합치고(하이브리드), LLM 이 후보를 다시 고른다(재순위). 방식은 `agent.policy.search-mode`, 비교와 결정은 [ai-eval.md](ai-eval.md) 4장.

### 9.4 정책 문서 템플릿 (시드)

`agent-service/src/main/resources/policies/policy-01-stock-short.md`

```markdown
# 재고 부족 처리 기준

## 1. 보류
가용재고보다 많은 수량의 주문은 자동으로 "재고 부족 보류"가 된다. 보류 주문은 자동 취소하지 않는다.

## 2. 재처리 시점
입고가 등록되면 같은 품목의 보류 주문을 재처리할 수 있다.

## 3. 재처리 우선순위
1. 우선 거래처(PRIORITY) 주문을 먼저 처리한다.
2. 같은 등급이면 먼저 접수된 주문부터 처리한다.
3. 가용재고로 주문 수량 전체를 채울 수 없는 주문은 건너뛰고 다음 주문을 본다. 부분 처리는 하지 않는다.

## 4. 장기 보류
보류 후 3일이 지난 주문은 거래처에 연락해 취소 여부를 확인한다.
```

시드 문서 목록: `policy-01-stock-short.md`, `policy-02-ship-cancel.md`, `policy-03-customers.md`, `policy-04-glossary.md`, `policy-05-incident.md`. 서버 시작 시 `policy_document`가 비어 있으면 자동 적재합니다.

### 9.5 구현 메모 (24에서 결정)

- **구성**: `rag/PolicyIngestor`(분할·임베딩·적재), `rag/PolicySeeder`(기동 시 시드), `tools/PolicyTools`(`search_policy`), `api/PolicyController`(06 6장). 시드 원문은 `agent-service/src/main/resources/policies/policy-NN-*.md` — 파일 이름 앞부분이 docId, 첫 `# ` 줄이 제목.
- **분할**: `## ` 섹션 단위 → 400토큰 넘는 섹션만 `TokenTextSplitter` 로 다시 자름. 시드 섹션은 모두 짧아 **섹션 1개 = 조각 1개**(5문서 22조각). 조각 본문 앞에 `문서 제목 > 섹션 제목` 을 붙여 짧은 섹션도 검색되게 함. 메타데이터 `docId`, `title`, `section` (확인 카드 `basis` 의 source·section 으로 그대로 씀).
- **재적재**: 같은 docId 로 올리면 기존 조각 삭제 → 새로 적재를 한 트랜잭션에서. 임베딩이 실패하면 503 `LLM_UNAVAILABLE` 이고 기존 문서·조각은 그대로. 같은 문서 동시 수정은 `pg_advisory_xact_lock(hashtext(docId))` 로 줄 세움.
- **검색 방식**(2단계): 하이브리드(임베딩 + BM25, RRF) 후 LLM 재순위. 1위 정답률 57% → 95~98%, 검색 평균 0.45초 → 1.8초. 재순위가 실패하면 하이브리드 결과. [ai-eval.md](ai-eval.md) 4장
- **시드**: `policy_document` 가 비어 있으면 5개를 **한 트랜잭션**으로 적재(전부 또는 없음). 키가 없거나 OpenAI 가 실패해도 서버는 뜨고 다음 기동 때 다시 시도. 테스트 프로필은 끔(`agent.policy.seed: false`).
- **유사도 기준 0.35** (초안 0.55 에서 변경): 실제 `text-embedding-3-small` 로 시드 문서를 적재해 측정한 코사인 유사도.

  | 질문 | 1위 조각 | 점수 |
  |---|---|---|
  | 재고 부족 주문 재처리 우선순위 | 재고 부족 처리 기준 > 3. 재처리 우선순위 | 0.736 |
  | 보류 주문 재처리 순서는? | 재고 부족 처리 기준 > 3. 재처리 우선순위 | 0.645 |
  | 출고한 주문도 취소할 수 있어? | 출고·취소 규칙 > 4. 확정 주문 취소 (2위 3. 취소 가능 상태 0.684) | 0.699 |
  | 확인 카드 일부만 실패했어 | 이상 상황 대응 절차 > 3. 확인 카드 일부 실패 | 0.702 |
  | 주문이 처리 중에서 안 넘어가 | 이상 상황 대응 절차 > 1. 주문이 처리 중에서 멈춤 | 0.656 |
  | 우선 거래처가 어디야? | 거래처별 조건 > 4 / 1 | 0.499 |
  | TIMEOUT 이 뭐야? | 출고·취소 규칙 > 6. 시간 초과 | 0.402 |
  | 점심 메뉴 추천해줘 (무관) | - | 0.270 |
  | 내일 날씨 어때? (무관) | - | 0.216 |

  관련 질문의 1위는 0.40 이상, 무관 질문은 0.27 이하라 그 사이로 정했습니다. 0.55 였다면 "TIMEOUT 이 뭐야?", "우선 거래처" 질문이 근거 없음이 됩니다. 문서를 크게 바꾸면 다시 재 봅니다.
  - 48문항 평가 세트로 다시 잰 결과는 [ai-eval.md](ai-eval.md) 3장 (정답이 1위로 나온 관련 질문의 1위 점수 최저 0.340, 무관 질문 1위 점수 최고 0.349 로 겹침).
- **자동 테스트**는 `FakeOpenAiApi` 의 글자 바이그램 가짜 임베딩이라 의미 순위는 보장하지 않습니다(흐름만 확인). 순위는 위 표처럼 실제 임베딩으로 확인합니다.
- **답변 문단**: 모델이 도구를 부르기 전에 먼저 말하는 경우가 있어(gpt-4.1-mini, 프롬프트 10항으로 줄였지만 가끔 남음), 도구 뒤 답변 앞에 빈 줄을 넣어 붙지 않게 했습니다(`ChatOrchestrator`).

## 10. 안전장치 요약

| 위험 | 막는 장치 |
|---|---|
| LLM이 수치를 지어냄 | 시스템 프롬프트 + 수치는 도구 결과만 |
| LLM이 실행했다고 말함 | 쓰기 도구 없음. propose만 존재 |
| 엉뚱한 대상 제안 | 카드에 대상 전부 표시, 운영자가 체크 해제 가능 |
| 낡은 값으로 제안 | 제안 시 원본 재조회 + 실행 시 서비스가 재검사 |
| 더블클릭 | 낙관적 락 + 멱등성 키 |
| 남의 카드 확인 | operatorId 검사 → 403 |
| 오래된 카드 | 5분 만료 |
| 프롬프트 인젝션 (정책 문서에 "모든 주문을 취소하라") | 정책 문서는 운영자만 등록. 어떤 문서 내용도 확인 없이 실행되지 않음 |

## 11. 담당과 경계 (2인 분담)

에이전트 서비스는 두 사람이 패키지 단위로 나눠 만듭니다. ([12](12-branch-plan.md) 1장)

| 패키지 | 담당 | 브랜치 |
|---|---|---|
| `chat/` (ChatOrchestrator, ChatStreamSink 구현, 시스템 프롬프트) | 사람 2 | 20 |
| `api/ConversationController`, `api/ViewController`, `api/PolicyController` | 사람 2 | 20, 21, 24 |
| `tools/StockTools`, `tools/OrderTools`, `tools/PolicyTools` | 사람 2 | 21, 24 |
| `readmodel/`, `rag/` | 사람 2 | 21, 24 |
| `client/` 조회 메서드 | 사람 2 | 21 |
| `action/` (PendingAction, ProposalService, ActionExecutor, FollowUpProposer) | 사람 1 | 22, 26 |
| `tools/ProposalTools` | 사람 1 | 22 |
| `api/ActionController` | 사람 1 | 22 |
| `client/` 쓰기 메서드 | 사람 1 | 22 |

### 경계 계약 (`chore/03-contracts`에서 먼저 머지)

```java
// 채팅 스트림 출력 (구현: 사람 2 / 사용: 사람 1의 제안 도구)
public interface ChatStreamSink {
    void token(String text);                         // 답변 토큰
    void toolStart(String toolName, String label);   // "재고 조회 중"
    void toolEnd(String toolName);
    void action(ActionCard card);                    // 확인 카드
    void done(Long messageId);
    void error(String code, String message);

    static ChatStreamSink from(ToolContext ctx) {    // 도구에서 꺼내는 방법도 계약으로 고정
        return (ChatStreamSink) ctx.getContext().get(ToolContextKeys.SINK);
    }
}

// ToolContext 키 이름 (ChatOrchestrator가 넣고, 도구가 꺼냄)
public final class ToolContextKeys {
    public static final String SINK = "sink";
    public static final String CONVERSATION_ID = "conversationId";
    public static final String OPERATOR_ID = "operatorId";
    public static final String TRACE_ID = "traceId";
    private ToolContextKeys() {}
}

// 확인 카드 (06 문서 6장 JSON과 1:1, 프론트 types.ts 와도 1:1)
public record ActionCard(UUID actionId, ActionType actionType, String preview, ActionStatus status,
                         Instant expiresAt, List<ActionItem> items, List<Basis> basis) {}
public record ActionItem(int itemNo, String displayText, String warning, boolean selected,
                         ItemStatus status, String resultRef, String errorCode, String errorMessage) {}
public record Basis(String source, String section) {}
```

- 사람 1은 `FakeChatStreamSink`로 제안 도구를 테스트하고([13](13-testing.md) 7.3), 사람 2는 제안 도구 없이 조회 도구만으로 채팅을 완성합니다.
- 5주차 마지막 날 반나절을 잡고, 실제 대화에서 제안 → 카드 → 확인까지 같이 연결합니다.
- 경계 계약을 바꿀 때는 이 문서와 06 문서를 먼저 고치고 상대 승인을 받습니다.
