# 트러블슈팅

> 개발 중에 만난 문제를 원인까지 찾아 코드나 설정으로 고친 사례 모음이다. 사례마다 증상 → 원인 → 해결 → 확인(수정 전후) 순서로 쓴다.
>
> 범위: 원인을 찾아 고친 것만 둔다. 실행하다 막혔을 때 보는 짧은 표는 [로컬 실행](../local-setup.md) 7장, 시연 중 대처는 [시연 대본](../demo-runbook.md)에 있다.
>
> 기준: 2026-12-22 develop · 12건 · 근거는 각 사례의 PR 본문과 현재 코드이다.

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 어떤 문제가 있었나? | 동시성·테스트 1건씩, AI 스트리밍 1건, SSE 3건, 프론트 1건, 인프라 3건, 성능 2건, 모두 12건이다 | 1장 |
| 비슷한 문제를 만나면 어디를 보나? | 분야별 표에서 증상이 닮은 사례를 고른다 | 2장 |
| 새 사례는 어떻게 추가하나? | 번호를 이어 붙이고 같은 틀로 쓴 뒤 1장 표에 한 줄을 더한다 | 3장 |

### 핵심 규칙

**1. 원인을 찾아 고친 것만 쓴다.**

"다시 켜면 된다" 수준의 대처는 [로컬 실행](../local-setup.md) 7장 표에 둔다. 섞으면 이 목록이 FAQ 가 된다.

**2. 수정 전과 후를 같은 방법으로 잰 결과를 남긴다.**

"고쳤다"만 쓰면 다시 생겼을 때 같은 문제인지 판단할 수 없다.

**3. 결정이 된 해결은 ADR 에 근거를 두고 여기서는 링크한다.**

같은 근거가 두 곳에 있으면 하나는 낡는다.

## 1. 사례 목록

사례는 12건이다. 해결한 날짜 순서이다.

| # | 증상 | 원인 | 해결 | PR |
|---|---|---|---|---|
| [01](01-order-lock-timeout.md) | 주문 잠금 대기 한도 3초가 걸리지 않음 | Hibernate 6.6 PostgreSQL 방언이 양수 `lock.timeout` 힌트를 무시 | `SET LOCAL lock_timeout` | [#11](https://github.com/kyuchory/OpsTalk/pull/11) |
| [02](02-timestamp-precision.md) | Linux CI 에서만 응답 시각이 DB 값과 다름 | `TIMESTAMPTZ` 는 마이크로초까지만 저장 | `Clock` 을 마이크로초로 자름 | [#15](https://github.com/kyuchory/OpsTalk/pull/15) |
| [03](03-chat-token-order.md) | 도구 앞에서 한 말이 도구 알림보다 늦게 나감 | `ChatClient` 가 응답을 다른 스레드로 넘김 | `ChatModel.stream` 직접 호출 | [#24](https://github.com/kyuchory/OpsTalk/pull/24) |
| [04](04-sse-timeout-error-log.md) | 정상적인 SSE 시간 초과가 503 ERROR 로 찍힘 | 공통 예외 처리기가 장애로 판단 | 전용 처리기, DEBUG 만 | [#32](https://github.com/kyuchory/OpsTalk/pull/32) |
| [05](05-sse-shutdown-delay.md) | 알림 서비스 종료가 30초 걸림 | graceful shutdown 이 열린 SSE 를 기다림 | 종료 시작 때 SSE 를 모두 닫음 | [#33](https://github.com/kyuchory/OpsTalk/pull/33) |
| [06](06-random-uuid-insecure-context.md) | IP 로 접속하면 전송·저장이 반응 없음 | `crypto.randomUUID` 는 https·localhost 에만 있음 | `getRandomValues` 로 대체 | [#34](https://github.com/kyuchory/OpsTalk/pull/34) |
| [07](07-kafka-data-lost.md) | `down` 후 `up` 하면 Kafka 데이터가 사라짐 | 데이터가 컨테이너 안 `/tmp` 에 있음 | `kafkadata` 볼륨 | [#39](https://github.com/kyuchory/OpsTalk/pull/39) |
| [08](08-nginx-stale-gateway-ip.md) | gateway 를 다시 만들면 화면 API 가 502 | Nginx 가 처음 찾은 IP 를 계속 씀 | 10초마다 다시 찾음 | [#39](https://github.com/kyuchory/OpsTalk/pull/39) |
| [09](09-gateway-dns-cache.md) | 서비스를 다시 켜도 90초 넘게 503 | Docker DNS TTL 600초 | gateway DNS 캐시 5초 | [#43](https://github.com/kyuchory/OpsTalk/pull/43) |
| [10](10-outbox-relay-throughput.md) | 주문이 초당 60건을 넘으면 확정이 몇 초씩 늦어짐 | outbox 릴레이가 배치마다 0.5초 쉼 | 밀려 있으면 쉬지 않고 이어 보냄 (초당 60 → 150건) | [#55](https://github.com/kyuchory/OpsTalk/pull/55) |
| [11](11-saga-throughput-bottlenecks.md) | 주문 처리량 병목을 단계별로 찾아 푼 과정 (Grafana 사진 포함) | 릴레이 쉼 → 리스너 1스레드 → 릴레이 행마다 응답 대기 | drain → 리스너 동시성 3 → 릴레이 묶음 비동기 발행 (초당 60 → 150 → 200건) | [#55](https://github.com/kyuchory/OpsTalk/pull/55), `refactor/listener-concurrency` |
| [12](12-sse-out-of-order-drop.md) | 재처리 후 "확정됨"이 새로고침해야 보임 | 리스너 3스레드로 알림 커밋 순서가 섞였는데 "마지막 id 이하면 건너뜀"으로 거름 | 최근에 보낸 id 1,000개로 거름 | `fix/noti-out-of-order` |

> 11건 중 6건은 CI 로그나 전체 기동 점검에서, 2건은 부하 측정에서 먼저 드러났다. 기능 테스트가 통과해도 로그와 종료·재시작을 따로 본다.

## 2. 분야별로 보기

분야는 7개이다.

| 분야 | 사례 | 공통점 |
|---|---|---|
| 동시성 | [01](01-order-lock-timeout.md) | 문서에 적은 방법이 실제 라이브러리에서 동작하는지 확인 |
| 테스트·환경 | [02](02-timestamp-precision.md) | 로컬과 CI 의 OS 차이 |
| AI·스트리밍 | [03](03-chat-token-order.md) | 스레드가 바뀌는 곳에서 순서가 뒤집힘 |
| SSE | [04](04-sse-timeout-error-log.md), [05](05-sse-shutdown-delay.md), [12](12-sse-out-of-order-drop.md) | 오래 열린 연결을 일반 요청처럼 다룸. 다른 곳의 변경(동시성)이 연결 쪽 전제를 깸 |
| 프론트 | [06](06-random-uuid-insecure-context.md) | localhost 에서만 확인 |
| 인프라 | [07](07-kafka-data-lost.md), [08](08-nginx-stale-gateway-ip.md), [09](09-gateway-dns-cache.md) | 컨테이너를 지우거나 다시 만들 때 사라지거나 바뀌는 것 |
| 성능 | [10](10-outbox-relay-throughput.md), [11](11-saga-throughput-bottlenecks.md) | 기능 테스트로는 안 보이고 부하를 올려야 드러남. 하나를 풀면 다음 병목이 드러남 |

> 인프라 3건은 모두 "다시 만들면" 생겼다. 시연처럼 껐다 켜는 장면이 있으면 그 장면을 미리 돌려 본다.

## 3. 새 사례 쓰는 법

파일 이름은 `NN-짧은-영문-설명.md` 이다. 틀은 5칸이다.

| 칸 | 쓰는 것 |
|---|---|
| 머리말 `>` | 분야, 서비스, 해결 PR(날짜), 결정(ADR), 코드 위치 |
| 0. 한눈에 보기 | 무엇이 문제였나 / 왜 생겼나 / 어떻게 고쳤나 / 어떻게 확인했나, 한 줄씩 |
| 1. 증상 | 어디서 처음 봤는지, 화면·로그에 무엇이 보였는지 |
| 2. 원인 | 왜 그렇게 동작했는지. 흐름이 있으면 `[경로]` 를 붙인 텍스트 그림 |
| 3. 해결 | 바꾼 것과 그 이유, 대가 |
| 4. 확인 | 수정 전과 후를 같은 방법으로 잰 결과 |

고치지 않고 남긴 것이 있으면 `5. 남은 것` 을 더한다. 마지막 `>` 줄에는 다음에 지킬 한 문장을 쓴다.

> 사례를 추가하면 1장 표, 2장 표, 루트 README 의 트러블슈팅 표를 함께 고친다.
