# ADR-0004. 이벤트 발행은 Transactional Outbox

| 상태 | 날짜 | 분류 | 출처 |
|---|---|---|---|
| 채택 | 2026-12-01 | 신뢰성 | 00 D4, 07 8장 |

## 맥락

DB 에 주문을 저장하고 Kafka 로 이벤트를 보내는 두 동작 중 하나만 성공하면, 주문은 있는데 예약이 안 되거나 그 반대가 됩니다.

## 결정

- 보낼 이벤트를 **업무 데이터와 같은 트랜잭션**에 `outbox` 테이블로 저장합니다(`OutboxAppender`).
- 별도 릴레이(`OutboxRelay`)가 미발행 행을 `FOR UPDATE SKIP LOCKED` 로 집어 Kafka 로 보냅니다.
- outbox·inbox 테이블은 JPA 엔티티 없이 JDBC 로 다룹니다 → [ADR-0020](0020-outbox-inbox-jdbc.md)

## 검토한 대안

- 저장 뒤 바로 Kafka 전송: 둘 중 하나만 성공할 수 있음 (00 D4 이유)

## 결과와 대가

- 좋은 점: DB 커밋이 되면 이벤트는 언젠가 반드시 나감
- 대가: 같은 이벤트가 두 번 나갈 수 있음(최소 1회) → 받는 쪽 중복 제거 [ADR-0005](0005-inbox-dedup.md)
- 대가: 릴레이 주기만큼 발행이 늦음

## 더 볼 곳

- [`OutboxAppender.java`](../../common/src/main/java/com/opstalk/common/outbox/OutboxAppender.java)
- [`OutboxRelay.java`](../../common/src/main/java/com/opstalk/common/outbox/OutboxRelay.java)
- [07 8장](../07-concurrency-idempotency.md)
