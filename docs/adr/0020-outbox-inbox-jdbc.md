# ADR-0020. Outbox·Inbox 는 JPA 엔티티 없이 JDBC

| 상태 | 날짜 | 분류 | 출처 |
|---|---|---|---|
| 채택 | 2026-12-04 | 구현 | 02 7장, 07 8장, 변경 이력 v0.7.1 |

## 맥락

common 모듈의 Outbox·Inbox 를 모든 서비스가 씁니다. JPA 엔티티로 만들면 서비스마다 `@EntityScan` 에 common 패키지를 추가해야 합니다.

## 결정

- `outbox`, `processed_events` 는 `JdbcTemplate` 으로 다룹니다. Outbox 는 `opstalk.outbox.enabled: true` 인 서비스(주문·재고)에만 등록합니다.
- Kafka 기본 설정은 common 이 가장 낮은 우선순위로 제공하고, 서비스 yml 에는 bootstrap·group-id 만 둡니다.

## 검토한 대안

- JPA 엔티티: 서비스마다 엔티티 스캔 설정이 필요

## 결과와 대가

- 좋은 점: 서비스는 의존성만 추가하면 동작
- 대가: 이 두 테이블은 SQL 을 직접 관리

## 더 볼 곳

- [`OutboxAppender.java`](../../common/src/main/java/com/opstalk/common/outbox/OutboxAppender.java)
- [`InboxGuard.java`](../../common/src/main/java/com/opstalk/common/inbox/InboxGuard.java)
