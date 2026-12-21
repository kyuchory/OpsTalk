# ADR-0027. 성능 지표는 Micrometer → Prometheus → Grafana 로 본다

| 상태 | 날짜 | 분류 | 출처 |
|---|---|---|---|
| 채택 | 2026-12-21 | 운영 | 11 9장, 12 33, 변경 이력 v1.1.0 |

## 맥락

1.0.0 까지는 기능이 맞는지(E2E S1~S15)만 확인했다. 부하를 걸었을 때 응답 시간, Saga 한 바퀴 시간, 어디가 먼저 밀리는지는 잴 방법이 없었다. 모든 서비스에 Actuator 가 있었지만 `health`·`info` 만 열려 있었다.

## 결정

- 서비스 7개가 `micrometer-registry-prometheus` 로 `/actuator/prometheus` 를 연다. 모든 지표에 `application` 태그(서비스 이름)를 붙이고, HTTP 응답 시간은 히스토그램으로 내보내 p50·p95·p99 를 Prometheus 에서 계산한다.
- Prometheus 가 compose 네트워크 안에서 15초마다 수집하고 7일 보관한다. Grafana 는 데이터 소스와 대시보드를 파일(`infra/grafana/`)로 미리 넣어 둔다.
- 둘 다 compose `monitoring` profile 에만 둔다. 평소 실행(`--profile app`)에는 뜨지 않는다.

## 검토한 대안

- `grafana/otel-lgtm` 한 컨테이너(Prometheus·Tempo·Loki·Grafana): 설정이 가장 적지만 개발용 이미지이고 구성 요소를 따로 설정해 볼 수 없다
- OpenTelemetry Collector 로 지표·추적을 함께 보냄: 추적까지 하려면 지금의 traceId(`TraceContext`, Gateway 발급)와 합치는 방법을 먼저 정해야 해서 2단계로 미룸
- 지표를 `app` profile 에 항상 띄움: 전체 실행 메모리(약 3.2GB)에 약 0.5GB 가 더해진다

## 결과와 대가

- 좋은 점: 서비스 코드를 고치지 않고 HTTP·JVM·DB 커넥션 풀 지표를 본다. 직접 만든 지표(Saga 시간, 미발행 outbox 등)를 같은 길로 더할 수 있다
- 대가: Gateway 의 `/actuator/*` 는 로그인 없이 열려 있어 `localhost:8080/actuator/prometheus` 도 밖에서 보인다(지표에 비밀값은 없음). 다른 서비스는 밖으로 포트를 열지 않는다
- 대가: SSE 요청은 연결이 끝날 때 한 번 기록돼 응답 시간이 몇 분 단위가 되므로 대시보드 쿼리에서 뺀다. Gateway 는 경로(`routeId`) 단위로만 재므로 SSE 가 섞인 notification·agent 경로의 p95 는 보지 않는다
- 남은 것: 분산 추적, 로그 수집, 알림 규칙

## 더 볼 곳

- [`infra/prometheus/prometheus.yml`](../../infra/prometheus/prometheus.yml)
- [`infra/grafana/dashboards/opstalk-overview.json`](../../infra/grafana/dashboards/opstalk-overview.json)
- [11 9장](../11-infra-local.md#9-지표-prometheus--grafana)
