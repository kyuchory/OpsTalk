# simulator 패키지

> 시뮬레이터의 모든 패키지와 파일입니다. 흐름은 [시뮬레이터 안내서](../services/simulator.md)에 있습니다.
>
> 경로 기준: `simulator/src/main/java/com/opstalk/simulator/` · 파일 13개 · 담당 사람 2 (코드를 읽고 정리함, 담당자 확인 필요)

## 1. 한눈에

시연용으로 외부 채널 주문을 몰아 넣는 작은 서비스입니다. DB 가 없고 진행 상황은 메모리에만 둡니다.

```
api/BurstController ──► burst/BurstService ──► client/OrderClient ─► 주문 서비스 POST /orders
                         (예약 실행기)    └──► client/StockClient ─► 재고 서비스 (품목 이름)
```

| 패키지 | 하는 일 | 의존하는 곳 (`import`) |
|---|---|---|
| `api` | HTTP 입구 | `burst` |
| `burst` | 주문 N건을 간격대로 보내고 진행 상황 기록 | `client`, `common.web`·`trace` |
| `client` | 주문·재고 서비스 호출 | `common.trace` |

## 2. `api/`

| 파일 | 종류 | 설명 |
|---|---|---|
| [`BurstController`](../../../simulator/src/main/java/com/opstalk/simulator/api/BurstController.java) | Controller | `POST /simulator/bursts`(시작, 202), `GET /simulator/bursts/{burstId}`(진행 상황) |
| [`BurstRequest`](../../../simulator/src/main/java/com/opstalk/simulator/api/BurstRequest.java) | record | `count`(1~500), `skus`(1~20개, 재고에 없는 코드도 됨 → `UNKNOWN_SKU` 보류), `intervalMs`(0~10000) |

API 계약은 [06 7장](../../06-api-spec.md) 이 원본입니다.

## 3. `burst/`

| 파일 | 종류 | 설명 |
|---|---|---|
| [`BurstService`](../../../simulator/src/main/java/com/opstalk/simulator/burst/BurstService.java) | Service | 시작할 때 거래처·품목 이름을 한 번 조회(실패면 502, 아무것도 보내지 않음) → 주문 N건을 `intervalMs` 간격으로 예약. 주문마다 무작위 거래처·품목·수량(1~20), 새 멱등 키, `channel=EXTERNAL`. 진행 상황은 최근 몇 건만 메모리에 |
| [`BurstSchedulerConfig`](../../../simulator/src/main/java/com/opstalk/simulator/burst/BurstSchedulerConfig.java) | Config | 주문 전송용 `ScheduledExecutorService`. 종료 시 `shutdownNow` |
| [`BurstAccepted`](../../../simulator/src/main/java/com/opstalk/simulator/burst/BurstAccepted.java) | record | 시작 응답(202) |
| [`BurstProgress`](../../../simulator/src/main/java/com/opstalk/simulator/burst/BurstProgress.java) | record | 진행 상황 `requested`·`sent`·`failed`. `sent + failed = requested` 이면 끝(`done()`) |
| [`BurstNotFoundException`](../../../simulator/src/main/java/com/opstalk/simulator/burst/BurstNotFoundException.java) | Exception | 없는(또는 오래돼 지워진) burst → 404 `NOT_FOUND` |
| [`SimulatorDownstreamException`](../../../simulator/src/main/java/com/opstalk/simulator/burst/SimulatorDownstreamException.java) | Exception | 시작 전 준비 실패 → 502 `DOWNSTREAM_FAILED` |

## 4. `client/`

| 파일 | 종류 | 설명 |
|---|---|---|
| [`OrderClient`](../../../simulator/src/main/java/com/opstalk/simulator/client/OrderClient.java) | Component | 주문 서비스: `customers()`(거래처 목록), `create(CreateOrder, idempotencyKey)`(주문 등록). 요청·응답 record `Customer`, `CreateOrder` 를 안에 둠 |
| [`StockClient`](../../../simulator/src/main/java/com/opstalk/simulator/client/StockClient.java) | Component | 재고 서비스: `stocks(skus)`(품목 이름) |
| [`ClientConfig`](../../../simulator/src/main/java/com/opstalk/simulator/client/ClientConfig.java) | Config | 두 서비스용 `RestClient`(`orderRestClient`, `stockRestClient`). traceId 를 `X-Trace-Id` 로 넘김 |
| [`ServicesProperties`](../../../simulator/src/main/java/com/opstalk/simulator/client/ServicesProperties.java) | Properties | `services.*`: 주문·재고 서비스 주소, 연결·응답 시간 제한 |

## 5. 진입점

| 파일 | 종류 | 설명 |
|---|---|---|
| [`SimulatorApplication`](../../../simulator/src/main/java/com/opstalk/simulator/SimulatorApplication.java) | class | Spring Boot 진입점 |

## 더 보기

[시뮬레이터 안내서](../services/simulator.md) · [패키지 안내서](README.md) · [06 7장](../../06-api-spec.md)
