# 15. 부하 테스트 시나리오

> 대상: 로컬 compose 전체(`app` + `monitoring` profile) · 도구: k6 · 지표: [11](11-infra-local.md) 9장 대시보드 2개
> 브랜치: `test/33c-load-k6` ([12](12-branch-plan.md)). 이 문서는 시나리오와 목표치이고, 측정 결과는 7장 표에 채운다.

## 1. 알고 싶은 것

| # | 질문 | 답을 주는 시나리오 |
|---|---|---|
| Q1 | 주문 1,000건이 한꺼번에 들어오면 마지막 주문이 확정·보류되기까지 몇 초인가 (가설 15~30초) | L2 |
| Q2 | 그때 병목은 어디인가: Outbox 릴레이 / 리스너 1스레드 / DB 커넥션 풀 / 메모리 | L1, L2, L6 |
| Q3 | 같은 품목에 재고보다 많은 주문이 동시에 오면 초과 예약이 없는가, 먼저 온 주문이 먼저 확정되는가 | L3 |
| Q4 | 출고·취소·입고가 섞여도 재고 불변식이 유지되는가 | L4 |
| Q5 | 30분 이상 돌려도 메모리·테이블이 안정적인가 | L5 |

범위 밖: 채팅(LLM 비용·외부 API 지연이 섞임), 알림 SSE 연결 수. 채팅은 확인 카드 실행(`opstalk_action_execution_seconds`)만 [13](13-testing.md) 6장 수동 점검으로 본다.

## 2. 구조에서 나오는 병목 가설

| # | 가설 | 근거 (코드) | 이 패턴이면 맞음 |
|---|---|---|---|
| H1 | Outbox 릴레이가 한 행씩 동기 전송해서 막힘 | `OutboxRelay`: 0.5초마다 100행, 행마다 `send().get()`(acks=all) 후 UPDATE | `opstalk_outbox_unpublished` 가 계속 오르고 `opstalk_outbox_oldest_age_seconds` > 1초인데 컨슈머 지연은 0 근처 |
| H2 | 리스너가 서비스당 1스레드라 막힘 | `@KafkaListener` concurrency 미설정(=1), 토픽 3파티션을 1스레드가 처리, 레코드마다 트랜잭션 | outbox 는 비어 있는데 `kafka_consumer_fetch_manager_records_lag`(stock-service, order-service 그룹)가 오름 |
| H3 | DB 커넥션 풀(Hikari 기본 10)이 모자람 | 등록 API·릴레이·리스너·지표 수집이 같은 풀을 씀 | `hikaricp_connections_pending` > 0, 등록 API p95 가 같이 오름 |
| H4 | JVM 256MB 메모리 | compose `mem_limit: 256m`, `-Xmx256m` | GC 멈춤 증가, 힙이 상한에 붙음, 컨테이너 재시작 |
| H5 | Gateway 가 먼저 막힘 | 모든 요청이 8080 을 지나감 | Gateway 경로 p95 ≫ 주문 서비스 `http.server.requests` p95 |
| H6 | 부하 발생기가 먼저 막힘 | k6 VU 부족, 시뮬레이터는 스레드 2개 | k6 `dropped_iterations` > 0, 시뮬레이터 진행이 목표 속도보다 느림 |

주문 1건이 확정되려면 이벤트 3개가 흐른다: `OrderCreated`(주문 릴레이) → `StockReserved`(재고 릴레이) → 주문 리스너가 `CONFIRMED` 로 바꾸고 `OrderConfirmed` 발행. 그래서 주문 릴레이는 주문당 2행, 재고 릴레이는 1행을 보낸다. 1,000건이면 주문 릴레이 2,000행, 재고 릴레이 1,000행이다.

## 3. 환경과 준비

| 항목 | 값 |
|---|---|
| 기동 | `docker compose -f infra/docker-compose.yml --profile app --profile monitoring up -d --build` |
| 초기화 | 시나리오마다 `./scripts/reset-demo.sh --yes` (시나리오끼리 섞이지 않게) |
| 대상 | Gateway `http://localhost:8080/api` (실사용 경로). 서비스 직접 호출은 H5 비교 때만 |
| 인증 | k6 `setup()` 에서 `POST /api/auth/login` (operator1) → `ACCESS_TOKEN` 쿠키 값을 VU 에 넘겨 `Cookie` 헤더로 보냄 (8시간 유효) |
| 쓰기 요청 | 모두 `Idempotency-Key` 필수. `load-{시나리오}-{VU}-{반복}` 처럼 매번 새 값 |
| 주문 본문 | `{ customerId: 1~4, sku, productName, quantity, channel: "EXTERNAL" }` |
| 품목 | 부하 전용 `L-001`~`L-004` 를 DB 에 재고 0 으로 만들고 입고 API 로 채움 (E2E 와 같은 방식, [13](13-testing.md) 3.1). 시드 품목은 시연 상태라 쓰지 않음 |
| 기록 | k6 `--summary-export`, Grafana 화면 캡처(시나리오 시작~끝 구간), 아래 SQL 결과 |
| 반복 | 같은 시나리오 3회, 중앙값을 기록. PC 사양(CPU·메모리)도 같이 적음 |

> Prometheus 수집 주기가 15초라 10~30초짜리 폭주는 그래프에 점 1~2개만 찍힌다. **L2·L3 의 완료 시간은 DB 시각으로 계산**하고, Grafana 는 병목 위치를 보는 데만 쓴다.

## 4. 시나리오

| # | 이름 | 부하 모양 (k6 executor) | 데이터 | 보는 것 |
|---|---|---|---|---|
| L0 | 기준선 | 1건/초, 2분 (`constant-arrival-rate`) | 4품목 각 10,000 | 부하 없을 때 Saga p50·p95, 등록 API p95 |
| L1 | 단계 증가 | 5 → 10 → 20 → 50 → 100건/초, 단계마다 2분 (`ramping-arrival-rate`) | 4품목 각 50,000 | Saga p95 와 outbox·지연이 **끝없이 커지기 시작하는 단계** = 처리 한계 |
| L2 | 1,000건 폭주 | 1,000건을 최대한 빨리 (`shared-iterations`, VU 50) | 4품목 각 10,000 | 마지막 주문 결정까지 시간(Q1), 그 동안 어느 지표가 먼저 쌓이는지(Q2) |
| L3 | 같은 품목 경합 | 500건을 5초 안에 한 품목으로 (`shared-iterations`, VU 50), 수량 1 | `L-001` 재고 100 | 확정 정확히 100, 초과 예약 0, 선착순 위반 수(Q3) |
| L4 | 혼합 | 20건/초, 10분. 등록 60% · 출고 15% · 취소 10% · 입고 5% · 조회 10% | 4품목 각 2,000 | 409 비율, 불변식, 출고·취소 동시(S9) 결과(Q4) |
| L5 | 장시간 | L1 에서 찾은 한계의 50%, 30분 | 4품목 각 100,000 | 힙·GC 추세, outbox·processed_events 행 수, 재시작 여부(Q5) |
| L6 | 병목 확인 실험 | L2 를 설정 하나씩 바꿔 다시 실행 | L2 와 같음 | 바꾼 설정이 완료 시간을 줄이는지 |

### L2 대안: 시뮬레이터로 폭주

`POST /api/simulator/bursts { count: 500, skus: [L-001…L-004], intervalMs: 0 }` 를 2번 → 1,000건. 실제 외부 채널 경로이지만 시뮬레이터가 스레드 2개로 순서대로 보내므로 **등록 속도 자체가 시뮬레이터에 묶인다**(H6). k6 결과와 비교용으로 한 번만 돌린다.

### L4 세부

| 동작 | 요청 | 대상 고르기 | 기대 응답 |
|---|---|---|---|
| 등록 | `POST /orders` | 4품목 무작위, 수량 1~5 | 202 |
| 출고 | `POST /orders/{id}/ship` | 이 VU 가 만든 CONFIRMED 주문 중 하나 (`GET /orders/{id}` 로 확인) | 200, 또는 취소와 겹치면 409 |
| 취소 | `POST /orders/{id}/cancel` | 최근 등록 주문 중 하나 (상태 무관) | 200, 이미 출고면 409 `INVALID_ORDER_STATE`, 잠금 3초 초과면 409 `ORDER_BUSY` |
| 입고 | `POST /stocks/{sku}/receipts` | 4품목 무작위, 수량 50 | 201 |
| 조회 | `GET /agent/views/orders?status=CONFIRMED`, `GET /stocks/{sku}` | - | 200 |

5% 는 같은 주문에 출고·취소를 동시에 보내 S9 를 부하 속에서 재현한다. 409 는 실패로 세지 않고 따로 센다(`expected_conflict` 카운터).

### L6 실험 목록

한 번에 하나만 바꾼다. 설정은 compose 환경 변수로 주고 실험이 끝나면 되돌린다.

| 실험 | 바꿀 것 | 확인하는 가설 |
|---|---|---|
| E1 | `opstalk.outbox.poll-interval` 500ms → 100ms | H1 (대기 시간 몫) |
| E2 | `opstalk.outbox.batch-size` 100 → 500 | H1 (한 주기 처리량 몫) |
| E3 | `spring.kafka.listener.concurrency` 1 → 3 (파티션 수) | H2 |
| E4 | `spring.datasource.hikari.maximum-pool-size` 10 → 20 | H3 |
| E5 | 주문·재고 서비스 `mem_limit`·`-Xmx` 256m → 512m | H4 |

E3 은 같은 주문 키의 순서는 유지되지만(키=orderId → 같은 파티션) 같은 품목의 처리 순서가 더 섞이므로 L3 도 같이 다시 돌린다.

## 5. 목표치 (제안, L0 결과를 보고 확정)

| 구분 | 지표 | 목표 |
|---|---|---|
| 응답 | 등록 API `POST /api/orders` p95 (k6 `http_req_duration`) | < 300ms (L1 20건/초까지) |
| 응답 | 5xx 비율 | 0% |
| Saga | `opstalk_order_saga_seconds` p95 | < 2초 (L1 20건/초까지), L0 는 < 1초 |
| 폭주 | L2 마지막 결정까지 시간 | < 30초 |
| 폭주 | L2 뒤 outbox·컨슈머 지연이 0 으로 돌아오는 시간 | < 60초 |
| 정합성 | 불변식 SQL, 초과 예약, TIMEOUT, 남은 PENDING | 모두 0 |
| 공정성 | L3 선착순 위반 수 | 기록만 (현재 설계는 보장하지 않음, 6.3) |
| 안정성 | L5 동안 컨테이너 재시작 · 힙 상한 도달 | 0회 |

## 6. 측정 방법

### 6.1 Grafana 에서 볼 패널

| 대시보드 | 패널 | 어느 가설 |
|---|---|---|
| OpsTalk 서비스 개요 | 서비스별 초당 요청·p95·5xx, Gateway 경로별 p95 | H5 |
| OpsTalk 서비스 개요 | DB 커넥션(사용 중 / 대기) | H3 |
| OpsTalk 서비스 개요 | 힙, GC 멈춤, CPU | H4 |
| OpsTalk Kafka·Saga | Saga 시간 p95·p50, Saga 처리 수 | 결과 |
| OpsTalk Kafka·Saga | 미발행 outbox, 가장 오래 기다린 미발행 outbox | H1 |
| OpsTalk Kafka·Saga | 컨슈머 지연, 소비 속도 | H2 |

처리량 한계는 "Saga 처리 수(초당)" 가 등록 속도를 따라가지 못하고 평평해지는 지점이다. 이때 outbox 가 쌓이면 H1, 지연이 쌓이면 H2 이다.

### 6.2 완료 시간 (L2, L3)

```sql
-- 첫 등록부터 마지막 결정까지 (load 품목만)
SELECT count(*)                                              AS orders,
       count(*) FILTER (WHERE status = 'PENDING')            AS still_pending,
       max(updated_at) FILTER (WHERE status IN ('CONFIRMED','STOCK_SHORT'))
         - min(created_at)                                   AS drain_time,
       max(created_at) - min(created_at)                     AS submit_time,
       percentile_cont(0.95) WITHIN GROUP (ORDER BY extract(epoch FROM updated_at - created_at))
                                                             AS saga_p95_sec
  FROM order_svc.orders
 WHERE sku LIKE 'L-%';
```

`drain_time - submit_time` 이 등록이 끝난 뒤 밀린 처리를 비우는 데 걸린 시간이다.

### 6.3 같은 품목 경합 (L3)

```sql
-- 초과 예약 없음: 확정 수량 합 = 재고 reserved ≤ on_hand
SELECT s.on_hand, s.reserved,
       (SELECT sum(quantity) FROM order_svc.orders WHERE sku = 'L-001' AND status = 'CONFIRMED') AS confirmed_qty
  FROM stock_svc.stock s WHERE s.sku = 'L-001';

-- 선착순 위반: 나보다 늦게 등록된 주문이 확정됐는데 나는 보류된 경우 (수량이 모두 1일 때)
SELECT count(*) AS fairness_violations
  FROM order_svc.orders o
 WHERE o.sku = 'L-001' AND o.status = 'STOCK_SHORT'
   AND o.order_id < (SELECT max(order_id) FROM order_svc.orders WHERE sku = 'L-001' AND status = 'CONFIRMED');
```

주문 이벤트 키가 orderId 라 같은 품목 주문이 3파티션에 흩어지고, 리스너는 파티션을 번갈아 읽는다. 그래서 재고 예약 순서가 등록 순서와 다를 수 있다(위반 > 0 예상). 위반 수가 크면 결정이 필요하다: 키를 sku 로 바꾸기 / 위반을 허용하고 보류 주문은 AI 재처리 제안([08](08-agent-ai.md))으로 우선순위 처리. 이 문서는 측정만 한다.

### 6.4 끝난 뒤 공통 검사

[13](13-testing.md) 3장 불변식 SQL 2개 + 아래.

```sql
SELECT count(*) FROM stock_svc.outbox WHERE published_at IS NULL;          -- 0
SELECT status, count(*) FROM order_svc.orders WHERE sku LIKE 'L-%' GROUP BY status;  -- PENDING·TIMEOUT 0
-- readModel 이 원본을 따라왔는지
SELECT count(*) FROM order_svc.orders o JOIN readmodel.order_status r USING (order_id)
 WHERE o.status <> r.status;                                               -- 0 (마지막 이벤트 후 5초 뒤)
```

PENDING 이 10분을 넘으면 타임아웃 스캔이 TIMEOUT 으로 바꾼다. **L1 고단계·L2 에서 처리가 10분 넘게 밀리면 정상 주문이 TIMEOUT 된다**. 이것이 이 구조의 실질적인 처리 한계선이다.

### 6.5 k6 스크립트 골격

```js
// load/orders.js — L2 예시. 다른 시나리오는 options.scenarios 만 바꿈
import http from 'k6/http';
import { check } from 'k6';

const API = __ENV.API || 'http://localhost:8080/api';
const SKUS = ['L-001', 'L-002', 'L-003', 'L-004'];

export const options = {
  scenarios: {
    burst: { executor: 'shared-iterations', vus: 50, iterations: 1000, maxDuration: '2m' },
  },
  thresholds: {
    'http_req_failed{type:create}': ['rate<0.001'],
    'http_req_duration{type:create}': ['p(95)<300'],
  },
};

export function setup() {
  const res = http.post(`${API}/auth/login`,
    JSON.stringify({ username: 'operator1', password: __ENV.OPS_PASSWORD }),
    { headers: { 'Content-Type': 'application/json' } });
  return { token: res.cookies.ACCESS_TOKEN[0].value };
}

export default function (data) {
  const sku = SKUS[Math.floor(Math.random() * SKUS.length)];
  const res = http.post(`${API}/orders`, JSON.stringify({
      customerId: 1 + Math.floor(Math.random() * 4), sku, productName: sku, quantity: 1, channel: 'EXTERNAL',
    }), {
      headers: {
        'Content-Type': 'application/json',
        'Idempotency-Key': `load-L2-${__VU}-${__ITER}-${Date.now()}`,
        Cookie: `ACCESS_TOKEN=${data.token}`,
      },
      tags: { type: 'create' },
    });
  check(res, { '202': (r) => r.status === 202 });
}
```

실행: `k6 run --summary-export=result-L2.json -e OPS_PASSWORD=... load/orders.js`

## 7. 결과 기록표

측정 결과의 원본(환경, 단계별 표, 1분 단위 추이, 병목 근거)은 [performance.md](performance.md)에 있다. 이 표는 요약과 링크만 둔다. 실제 측정은 아래 대응표처럼 이 문서와 번호·조건이 조금 다르다 (스크립트: [load-test/](../load-test/README.md)).

| 이 문서 | 실제 측정 (performance.md) | 다른 점 |
|---|---|---|
| L0 기준선 | L1 | 5건/초 1분, C-300 한 품목 |
| L1 단계 증가 | L2 (2회) | 10 → 20 → 30 → 40 → 50 → 60 → 80 → 100 …건/초, 단계마다 10초 올리고 2분 유지. 중단 기준(outbox 대기 10초 등)에서 멈춤 |
| L3 같은 품목 경합 | L3 | B-200 가용 50 에 200건 한꺼번에 (VU 200). 선착순 위반 수는 2026-12-22 측정부터 잼 |
| L4 혼합 | L4 | 42건/초 10분, 등록 60 · 조회 20 · 출고 10 · 취소 10 % (입고 없음, 수량 1, C-300) |
| L2, L5, L6 | 측정 안 함 | |

| 시나리오 | 일시·커밋 | 등록 p95 | Saga p95 | 처리 한계(건/초) | 완료 시간 | 먼저 쌓인 지표 | 불변식 | 메모 |
|---|---|---|---|---|---|---|---|---|
| L0 | 2026-12-21 · 4191b89 | 35.8ms | 0.96초 | - | - | - | - | [performance.md 3.1](performance.md#31-실행-기록) |
| L1 | 2026-12-21 · 4191b89 | 60건/초 단계 19ms · 9ms (2회) | 60건/초 단계 1.34초 · 1.05초 | **60** | - | 주문 서비스 미발행 outbox (H1) | 실패 0% | 80건/초부터 outbox 쌓임, 100건/초 중단. [3.2](performance.md#32-l2-1회차-단계별) · [3.5](performance.md#35-l2-2회차-반복) · [4장](performance.md#4-병목-주문-서비스-outbox-릴레이) |
| L1 (릴레이 개선 후) | 2026-12-21 · [#55](https://github.com/kyuchory/OpsTalk/pull/55) | 150건/초 단계 14ms | 150건/초 단계 1.41초 | **150** | - | 컨슈머 지연 (H2) | 166,396건 확정 = 예약 | outbox 대기 끝까지 2초 이하. [5장](performance.md#5-개선-1-가득-찬-배치는-쉬지-않고-이어-보내기) |
| L1 (리스너 동시성 3) | 2026-12-22 · `refactor/listener-concurrency` 76f0e1d | 150건/초 단계 41ms | 150건/초 단계 2.14초 | **150** | - | 주문 서비스 미발행 outbox (H1 다시) | 실패 0% | 컨슈머 지연 0. 200건/초 시작 30초 만에 outbox 대기 12.3초로 중단. [6.2](performance.md#62-개선-2-리스너-동시성-3) |
| L1 (+ 릴레이 묶음 발행) | 2026-12-22 · `refactor/listener-concurrency` a0bd4d5 | 200건/초 단계 95ms | 200건/초 단계 7.70초 | **200** | - | 리스너 3스레드 포화 · 기계 CPU 79% | 실패 0% | 200건/초 단계 업무 TPS 179.5 (1스레드 185.3). 250건/초에서 Saga p95 21.8초로 중단. [6.3](performance.md#63-개선-3-릴레이-묶음-비동기-발행) · [6.4](performance.md#64-전후-비교-200건-단계) |
| L2 (k6) | 측정 안 함 | | | - | | | | |
| L2 (시뮬레이터) | 측정 안 함 | | | - | | | | |
| L3 | 2026-12-21 · 4191b89 | 1.55초 (순간 200건) | - | - | - | - | 확정 50 · 보류 150 · 예약 +50 · 가용 0 | 위반 수: 재지 않음. [3.3](performance.md#33-l3-같은-품목-동시-200건) |
| L3 (리스너 동시성 3) | 2026-12-22 · 76f0e1d · a0bd4d5 | 1.52초 · 1.86초 | - | - | - | - | 확정 50 · 보류 150 · 예약 +50 · 가용 0 (2회 모두) | 위반 수: 8 · 4. [6.6](performance.md#66-l3-같은-품목-동시-200건) |
| L4 | 2026-12-21 · 4191b89 | 41.0ms | 1초 안팎 | - | - | 없음 | C-300 예약 = 확정 주문 수 (10,321) | 409 비율: 0%. [3.4](performance.md#34-l4-혼합-운영-10분) |
| L5 | 측정 안 함 | | | - | - | | | 힙 추세: L4 10분 동안은 늘지 않음 |
| L6 E1~E5 | 측정 안 함 | | | | | | | 바꾼 설정·차이 |

**가설 판정 (2026-12-22):** H1 은 #55 로 풀렸다가, 리스너를 늘리자 행마다 Kafka 응답을 기다리는 방식 때문에 다시 나타났고 묶음 발행으로 풀었다. H2 는 맞았다(리스너 바쁨 1.0 · poll 대기 0 · 컨슈머 지연 증가 → 3스레드로 지연 0). H3 은 아니다(커넥션 대기는 순간 한 번, 타임아웃 0). 지금 업무 TPS 상한(약 180)의 원인은 같은 품목 행 잠금과 기계 CPU 로 보고, 나누는 측정은 남았다 ([performance.md 6.5](performance.md#65-지금-한계와-다음-측정)). <!-- 확인 필요: 추론으로 추가 — 상한 원인 분리는 측정하지 않음 -->
