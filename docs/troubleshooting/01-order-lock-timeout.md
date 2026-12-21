# 01. 주문 잠금 대기 한도 3초가 걸리지 않는다

> 분야: 동시성 · 서비스: 주문 · 해결: [#11](https://github.com/kyuchory/OpsTalk/pull/11) (2026-12-07) · 코드: [`OrderLockingImpl`](../../order-service/src/main/java/com/opstalk/order/infra/OrderLockingImpl.java)

## 0. 한눈에 보기

| 질문 | 한 줄 답 |
|---|---|
| 무엇이 문제였나 | 문서대로 `@QueryHints(lock.timeout = 3000)` 를 쓰면 주문 행 잠금을 한도 없이 기다린다 |
| 왜 생겼나 | Hibernate 6.6 PostgreSQL 방언이 양수 잠금 대기 시간을 무시한다 |
| 어떻게 고쳤나 | 잠그기 직전 `SET LOCAL lock_timeout = 3000`, 잠근 뒤 `DEFAULT` 로 되돌린다 |
| 어떻게 확인했나 | 다른 트랜잭션이 잠근 주문을 잠그면 3초 기다린 뒤 실패한다(2.5~6초 확인) |

## 1. 증상

주문 상태를 바꾸는 요청은 주문 행을 `FOR UPDATE` 로 잠근다. [07](../07-concurrency-idempotency.md) 3장은 잠금 대기를 3초로 제한하고, 넘기면 409 `ORDER_BUSY` 로 답하기로 정했다.

처음 문서는 JPA 힌트 `@QueryHints(lock.timeout = 3000)` 를 쓰라고 적었다. 이 힌트로는 대기 한도가 걸리지 않는다.

## 2. 원인

Hibernate 6.6 의 `PostgreSQLDialect.withTimeout` 은 잠금 대기 값 중 `0`(NOWAIT)과 SKIP LOCKED 만 SQL 에 반영한다. 3000 같은 양수는 버려진다.

PostgreSQL 의 `FOR UPDATE` 에는 대기 시간을 적는 문법이 없다. 그래서 힌트가 버려지면 앞선 트랜잭션이 끝날 때까지 기다린다.

## 3. 해결

잠금 문장 앞뒤로 세션 설정을 바꾼다. 멱등성 실행기 `IdempotencyExecutor` 와 같은 방식이다.

```
SET LOCAL lock_timeout = 3000  ─▶  SELECT … FOR UPDATE  ─▶  SET LOCAL lock_timeout = DEFAULT
```

| 결정 | 이유 |
|---|---|
| `SET LOCAL` | 이 트랜잭션에만 걸린다 |
| 잠근 뒤 `DEFAULT` | 같은 트랜잭션의 다른 문장(outbox 기록 등)에는 한도가 걸리지 않는다 |

3초를 넘기면 `PessimisticLockingFailureException` 이 나고 트랜잭션은 롤백된다. 07 3장도 이 방식으로 고쳤다.

## 4. 확인

`OrderRepositoryIntegrationTest` 가 실제 PostgreSQL 로 확인한다.

| 테스트 | 확인하는 것 |
|---|---|
| `다른_트랜잭션이_잠근_주문은_3초_기다린_뒤_실패한다` | 대기 시간 2.5~6초 |
| `잠금이_풀리면_기다리던_쪽이_바뀐_최신_상태를_본다` | `pg_stat_activity` 로 실제 대기를 확인한 뒤 앞 트랜잭션 커밋 |
| `잠근_뒤에는_대기_한도가_원래대로_돌아온다` | 같은 트랜잭션의 다음 문장 |

> 주문 잠금 대기 한도는 JPA 힌트가 아니라 `SET LOCAL lock_timeout` 으로 건다.
