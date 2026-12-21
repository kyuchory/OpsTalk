# 02. Linux CI 에서만 응답 시각이 DB 값과 다르다

> 분야: 테스트·환경 · 서비스: 주문, 알림 · 해결: [#15](https://github.com/kyuchory/OpsTalk/pull/15) (2026-12-07) · 코드: [`ClockConfig`](../../order-service/src/main/java/com/opstalk/order/config/ClockConfig.java)

## 0. 한눈에 보기

| 질문 | 한 줄 답 |
|---|---|
| 무엇이 문제였나 | 로컬에서는 통과하던 테스트가 CI(Linux)에서 응답·이벤트 시각과 DB 값이 달라 실패했다 |
| 왜 생겼나 | Linux 시계는 마이크로초보다 정밀한 값을 주는데, PostgreSQL `TIMESTAMPTZ` 는 마이크로초까지만 저장한다 |
| 어떻게 고쳤나 | 서비스가 쓰는 `Clock` 을 1마이크로초 단위로 자른다 |
| 어떻게 확인했나 | `ClockConfigTest`, CI 에서 `OrderCreateIntegrationTest` 통과 |

## 1. 증상

주문 등록 API 를 만들 때 생긴 일이다. 응답의 `createdAt`, 이벤트의 시각을 DB 에 저장된 값과 비교하는 테스트가 CI 에서만 실패했다.

## 2. 원인

같은 시각이 두 곳에 다른 정밀도로 남았다.

| 어디 | 정밀도 |
|---|---|
| 응답·이벤트 (메모리의 `Instant`) | 시계가 주는 그대로 |
| DB (`TIMESTAMPTZ`) | 마이크로초 |

로컬(macOS) 시계는 마이크로초 단위여서 두 값이 같았다. CI(Linux)에서는 메모리 값에 마이크로초 아래 자리가 남아 비교가 어긋났다. <!-- 확인 필요: 추론으로 추가 -->

## 3. 해결

`ClockConfig` 가 `Clock.tick(Clock.systemUTC(), Duration.of(1, ChronoUnit.MICROS))` 를 빈으로 내놓는다. 시각을 만드는 코드는 모두 이 `Clock` 을 쓴다.

| 서비스 | 적용 |
|---|---|
| 주문 | 적용 (#15) |
| 알림 | 적용 (#23, 알림 서비스를 만들 때 같이 둠) |
| 재고 | 적용하지 않음. 시각을 DB 값과 비교하는 테스트가 생기면 같은 문제가 드러날 수 있다 (#15 리뷰 메모) |

## 4. 확인

- `ClockConfigTest > 시계는_DB_정밀도와_같은_마이크로초_단위로_자른다()`: 시각의 나노초를 1000 으로 나눈 나머지가 0 이다.
- CI 에서 `OrderCreateIntegrationTest` 8개가 통과했다.

> DB 에 저장하고 다시 비교할 시각은 DB 정밀도(마이크로초)로 처음부터 잘라서 만든다.
