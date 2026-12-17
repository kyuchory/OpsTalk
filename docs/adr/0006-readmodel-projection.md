# ADR-0006. 목록·집계 조회는 readModel 프로젝터

| 상태 | 날짜 | 분류 | 출처 |
|---|---|---|---|
| 채택 | 2026-12-01 | 구조 | 00 D6, 09 1·2장 |

## 맥락

"A-100 때문에 보류된 주문, 지금 재고로 풀 수 있어?" 같은 질문은 주문과 재고를 JOIN 해야 합니다. 그런데 [ADR-0001](0001-service-boundaries.md) 로 스키마를 나눠 어느 계정도 둘 다 읽을 수 없습니다.

## 결정

- readModel 프로젝터가 주문·재고 이벤트를 받아 `readmodel` 스키마의 조회 테이블(`order_status`, `stock_snapshot`)에 모읍니다.
- 단건 최신 값은 원본 서비스 API, 목록·집계는 readModel 에서 읽습니다.
- 재고 스냅샷은 버전을 비교해 옛 이벤트가 새 값을 덮어쓰지 않게 합니다.

## 검토한 대안

- 에이전트 계정에 주문·재고 스키마 읽기 권한 부여: 경계가 깨져 일부러 막음 (09 2장)

## 결과와 대가

- 좋은 점: JOIN 한 번으로 답하고, 조회가 많아도 원본 서비스에 부하가 없음
- 대가: 몇 초 늦은 값이 보일 수 있음 → 작업 직전에는 원본을 다시 조회(후속 제안도 지금 가용 재고를 재고 서비스에서 확인)
- 대가: 조회 테이블을 바꾸면 Kafka 오프셋을 되돌려 재구축(09 6장)

## 더 볼 곳

- [`ReadModelEventListener.java`](../../readmodel-projector/src/main/java/com/opstalk/projector/application/ReadModelEventListener.java)
- [`ReadModelQueries.java`](../../agent-service/src/main/java/com/opstalk/agent/readmodel/ReadModelQueries.java)
- [09 readModel](../09-readmodel.md)
