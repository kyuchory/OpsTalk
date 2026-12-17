# ADR-0010. AI 는 제안만, 실행은 운영자 확인 후 서비스 API 로

| 상태 | 날짜 | 분류 | 출처 |
|---|---|---|---|
| 채택 | 2026-12-01 | AI | 00 D7·D11, 08 1·7장 |

## 맥락

LLM 은 잘못 이해하거나 없는 값을 지어낼 수 있습니다. 그 판단이 곧바로 주문·재고 변경으로 이어지면 위험합니다.

## 결정

- 에이전트의 쓰기 도구는 `propose_*` 뿐이고, 결과는 **확인 카드**(`pending_action`, 5분 만료)입니다.
- 운영자가 [예]를 눌러야 에이전트가 주문·재고 서비스의 쓰기 API 를 호출합니다. 상태 규칙은 서비스가 원본으로 다시 검사합니다.
- LLM 이 SQL 을 만들지 않습니다. 미리 만든 조회 도구만 씁니다.
- 카드 실행은 낙관적 락(`@Version`)과 항목별 멱등성 키(`actionId:itemNo`)로 한 번만 일어납니다.

## 검토한 대안

- LLM 이 직접 쓰기 API 호출: 오판이 곧 데이터 변경 (00 D7 이유)
- LLM 이 SQL 생성: 위험한 쿼리 가능 (00 D11 이유)

## 결과와 대가

- 좋은 점: AI 오류가 나도 데이터가 바뀌지 않음(정책 문서 '이상 상황 대응' 4장)
- 대가: 운영자가 한 번 더 눌러야 하고, 카드가 5분 뒤 만료됨

## 더 볼 곳

- [`ProposalService.java`](../../agent-service/src/main/java/com/opstalk/agent/action/ProposalService.java)
- [`ActionService.java`](../../agent-service/src/main/java/com/opstalk/agent/action/ActionService.java)
- [`ActionExecutor.java`](../../agent-service/src/main/java/com/opstalk/agent/action/ActionExecutor.java)
- [08 7장](../08-agent-ai.md)
