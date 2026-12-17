# simulator 패키지

> 시뮬레이터의 패키지 3개와 파일 13개가 각각 무슨 일을 하는지 정리한 문서이다. 파일을 열었을 때 찾아보는 사전 역할을 하며, 흐름은 [시뮬레이터 안내서](../services/simulator.md)가 맡는다.
>
> 경로 기준: `simulator/src/main/java/com/opstalk/simulator/` · 파일 13개 · 담당 사람 2 (코드를 읽고 정리했으며, 담당자 확인이 필요하다)

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 시뮬레이터는 무엇을 하는가? | 시연용으로 외부 채널 주문 N건을 간격대로 주문 서비스에 보낸다 | 2장 |
| 진행 상황은 어디 남는가? | DB 없이 메모리에 최근 몇 건만 둔다 | 2장 |
| 시작이 실패하면 주문이 일부만 나가는가? | 아니다. 준비 조회가 실패하면 502 이고 아무것도 보내지 않는다 | 2장 |

### 핵심 규칙

**1. 준비 조회가 실패하면 한 건도 보내지 않는다.**

시작할 때 거래처·품목 이름을 한 번 조회하고, 실패하면 502 `DOWNSTREAM_FAILED` 로 끝낸다.

**2. 주문마다 새 멱등 키를 쓴다.**

그래서 같은 burst 안의 주문이 서로 중복으로 걸러지지 않는다. <!-- 확인 필요: 추론으로 추가 -->

### 전체 그림

파일이 13개라 그림 없이 흐름도로 본다.

```
[시작]  api/BurstController ─▶ burst/BurstService ─▶ client/OrderClient.customers, client/StockClient.stocks (준비 조회)
[전송]  예약 실행기 (intervalMs 마다) ─▶ client/OrderClient.create ─▶ 주문 서비스 POST /orders
[조회]  api/BurstController ─▶ burst/BurstService ─▶ 메모리의 BurstProgress
```

| 패키지 | 하는 일 | 하지 않는 일 | 의존하는 곳 (`import`) |
|---|---|---|---|
| `api` | HTTP 입구 | 진행 상황 보관 | `burst` |
| `burst` | 주문 N건을 간격대로 보내고 진행 상황을 기록한다 | HTTP 호출 구현 | `client`, `common.web`·`trace` |
| `client` | 주문·재고 서비스 호출 | 전송 간격 판단 | `common.trace` |

> DB 가 없어서 재시작하면 진행 상황은 사라진다. <!-- 확인 필요: 추론으로 추가 -->

## 1. `api/`

파일 2개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`BurstController`](../../../simulator/src/main/java/com/opstalk/simulator/api/BurstController.java) | Controller | `POST /simulator/bursts` (시작, 202), `GET /simulator/bursts/{burstId}` (진행 상황) |
| [`BurstRequest`](../../../simulator/src/main/java/com/opstalk/simulator/api/BurstRequest.java) | record | 시작 요청 본문 (아래 표) |

| 필드 | 범위 | 비고 |
|---|---|---|
| `count` | 1~500 | 보낼 주문 수 |
| `skus` | 1~20개 | 재고에 없는 코드도 된다. 그 주문은 `UNKNOWN_SKU` 로 보류된다 |
| `intervalMs` | 0~10000 | 주문 사이 간격 |

> API 계약의 원본은 [06 7장](../../06-api-spec.md)이다.

## 2. `burst/`

파일 6개이다. 서비스·설정 2개, record 2개, 예외 2개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`BurstService`](../../../simulator/src/main/java/com/opstalk/simulator/burst/BurstService.java) | Service | 준비 조회 뒤 주문 N건을 `intervalMs` 간격으로 예약한다. 진행 상황은 최근 몇 건만 메모리에 둔다 |
| [`BurstSchedulerConfig`](../../../simulator/src/main/java/com/opstalk/simulator/burst/BurstSchedulerConfig.java) | Config | 주문 전송용 `ScheduledExecutorService`. 종료 시 `shutdownNow` 한다 |
| [`BurstAccepted`](../../../simulator/src/main/java/com/opstalk/simulator/burst/BurstAccepted.java) | record | 시작 응답 (202) |
| [`BurstProgress`](../../../simulator/src/main/java/com/opstalk/simulator/burst/BurstProgress.java) | record | 진행 상황 `requested`·`sent`·`failed`. `sent + failed = requested` 이면 끝이다 (`done()`) |

`BurstService` 가 만드는 주문 한 건은 아래와 같다.

| 값 | 정하는 방법 |
|---|---|
| 거래처, 품목 | 무작위 |
| 수량 | 1~20 무작위 |
| 멱등 키 | 주문마다 새로 만든다 |
| 채널 | `channel=EXTERNAL` |

| 예외 | HTTP | 언제 |
|---|---|---|
| [`BurstNotFoundException`](../../../simulator/src/main/java/com/opstalk/simulator/burst/BurstNotFoundException.java) | 404 `NOT_FOUND` | 없거나 오래돼 지워진 burst 를 조회할 때 |
| [`SimulatorDownstreamException`](../../../simulator/src/main/java/com/opstalk/simulator/burst/SimulatorDownstreamException.java) | 502 `DOWNSTREAM_FAILED` | 시작 전 준비 조회가 실패했을 때 |

## 3. `client/`

파일 4개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`OrderClient`](../../../simulator/src/main/java/com/opstalk/simulator/client/OrderClient.java) | Component | 주문 서비스 호출. `customers()` (거래처 목록), `create(CreateOrder, idempotencyKey)` (주문 등록). 요청·응답 record `Customer`, `CreateOrder` 를 안에 둔다 |
| [`StockClient`](../../../simulator/src/main/java/com/opstalk/simulator/client/StockClient.java) | Component | 재고 서비스 호출. `stocks(skus)` (품목 이름) |
| [`ClientConfig`](../../../simulator/src/main/java/com/opstalk/simulator/client/ClientConfig.java) | Config | 두 서비스용 `RestClient` (`orderRestClient`, `stockRestClient`). traceId 를 `X-Trace-Id` 로 넘긴다 |
| [`ServicesProperties`](../../../simulator/src/main/java/com/opstalk/simulator/client/ServicesProperties.java) | Properties | `services.*`: 주문·재고 서비스 주소, 연결·응답 시간 제한 |

## 4. 진입점

파일 1개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`SimulatorApplication`](../../../simulator/src/main/java/com/opstalk/simulator/SimulatorApplication.java) | class | Spring Boot 진입점 |

## 더 보기

[시뮬레이터 안내서](../services/simulator.md) · [패키지 안내서](README.md) · [06 7장](../../06-api-spec.md)
