# 부하 테스트 (k6)

> 주문 등록을 중심으로 OpsTalk 이 초당 몇 건까지 버티는지, 먼저 밀리는 곳이 어디인지 재는 스크립트이다. 결과와 해석은 [docs/performance.md](../docs/performance.md)에 있다.
>
> 기준: k6 `grafana/k6:1.3.0` 컨테이너 · 설치할 것 없음 · 화면과 같은 길(gateway, 로그인 쿠키, `Idempotency-Key`)로 부른다.

## 0. 한눈에 보기

| 질문 | 한 줄 답 |
|---|---|
| 무엇이 필요한가? | 앱과 `monitoring` profile 이 떠 있으면 된다 |
| 어떻게 돌리나? | `./load-test/run.sh l1` ~ `l4` |
| 결과는 어디서 보나? | Grafana 「OpsTalk 부하 테스트」, `load-test/results/` 의 k6 요약 JSON, 실행 기록과 해석은 [docs/performance.md](../docs/performance.md), L2 는 `report.py` 로 단계별 표 |

```bash
docker compose -f infra/docker-compose.yml --profile app --profile monitoring up -d
./scripts/reset-demo.sh --yes        # 시연 시작 상태 (L3 는 이 직후여야 함)
./load-test/run.sh l1
./load-test/run.sh l2
python3 load-test/report.py load-test/results/l2-ramp-<시각>.json
./load-test/run.sh l3
RATE=35 ./load-test/run.sh l4
./scripts/reset-demo.sh --yes        # 끝나면 다시 시연 시작 상태로
```

## 1. 시나리오

시나리오는 4개이다. 모두 주문 1건에 1개씩이고, 거래처는 시드 4곳 중 무작위이다.

| # | 파일 | 하는 일 | 부하 | 확인 |
|---|---|---|---|---|
| L1 | `l1-baseline.js` | 주문 등록 (C-300) | 초당 5건, 1분 (300건) | 부하 없을 때의 응답·Saga 시간 |
| L2 | `l2-ramp.js` | 주문 등록 (C-300) | 초당 10·20·30·40·50·60·80·100·150·200·250·300건, 단계마다 10초 올리고 2분 유지 | 단계별 처리량·p95·Saga·outbox. 중단 기준에서 멈춤 |
| L3 | `l3-same-sku.js` | B-200 가용을 50 으로 맞추고 200건을 한꺼번에 | 순간 200건 | 확정 50, 보류 150, 예약 +50, 가용 0 |
| L4 | `l4-mixed.js` | 등록 60% · 조회 20% · 출고 10% · 취소 10% | `RATE`(기본 35)건/초, 10분 | 시간이 지나도 지연·힙이 쌓이지 않는지 |

L4 의 출고·취소는 VU 가 3초 이상 전에 등록한 자기 주문에 보낸다. 그런 주문이 없으면 등록한다. 아직 `PENDING` 이라 409 가 나면 정상 거절로 보고 실패로 세지 않는다.

## 2. L2 중단 기준

감시 시나리오가 10초마다 Prometheus 를 조회해 하나라도 넘으면 테스트를 멈춘다. 콘솔에 넘은 기준과 단계가 찍힌다.

| 기준 | 쿼리 | 한계 |
|---|---|---|
| 미발행 outbox 대기 | `max(opstalk_outbox_oldest_age_seconds)` | 10초 |
| 주문 등록 p95 | gateway `order` 경로 POST, 최근 1분 | 1초 |
| 주문 등록 5xx | 같은 경로, 최근 1분 | 1% |
| Saga p95 | `opstalk_order_saga_seconds`, 최근 1분 | 10초 (소비가 밀려 outbox 는 비어도 Saga 가 길어지는 경우) |

"버티는 처리량"은 처음 넘은 단계의 바로 앞 단계이다. k6 자신의 p95 는 테스트 시작부터 누적이라 단계 판단에 쓰지 않는다.

## 3. 파일

| 파일 | 하는 일 |
|---|---|
| `run.sh` | k6 컨테이너를 compose 네트워크(`opstalk_default`)에서 실행. 결과를 Prometheus 로 보냄(remote write) |
| `lib/api.js` | 로그인, 주문 등록·출고·취소, 재고 조회·입고, 상태별 주문 수, Prometheus 조회 |
| `lib/summary.js`, `lib/text-summary.js` | 결과 JSON 저장, 요청 이름별 요약 |
| `report.py` | L2 결과 JSON 의 단계마다, 유지 구간 뒤쪽 100초를 Prometheus 에서 재어 표로 찍음 |

> 각 시나리오는 시작할 때 필요한 재고를 입고 API 로 채운다. 로컬 DB 에 주문이 수만 건 쌓이므로 끝나면 `reset-demo.sh` 를 돌린다.
