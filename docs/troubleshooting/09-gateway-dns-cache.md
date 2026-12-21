# 09. 서비스를 다시 켜도 90초 넘게 503 이다

> 분야: 인프라 · 서비스: Gateway · 해결: [#43](https://github.com/kyuchory/OpsTalk/pull/43) (2026-12-17) · 결정: [ADR-0025](../adr/0025-gateway-dns-cache-5s.md) · 코드: [`DnsCacheConfig`](../../gateway/src/main/java/com/opstalk/gateway/route/DnsCacheConfig.java)

## 0. 한눈에 보기

| 질문 | 한 줄 답 |
|---|---|
| 무엇이 문제였나 | 서비스 여러 개를 껐다 켜면, 서비스가 healthy 인데도 gateway 가 계속 503 을 돌려줬다 |
| 왜 생겼나 | Docker DNS 가 TTL 을 600초로 알려 줘서 gateway 가 예전 IP 를 최대 10분 기억했다 |
| 어떻게 고쳤나 | gateway HTTP 클라이언트의 DNS 캐시를 최대 5초(`services.dns-cache-ttl: 5s`)로 제한했다 |
| 어떻게 확인했나 | 두 서비스의 IP 를 서로 바꾼 뒤: 수정 전 90초 동안 503, 수정 후 바로 200 |

## 1. 증상

시연 준비(#42) 중에 발견했다. 장애 시연은 서비스를 껐다 켠다. 여러 개를 껐다 켜면 컨테이너 IP 가 서로 바뀔 수 있다.

그러면 주문 서비스로 갈 요청이 예전 IP 로 간다. 서비스가 정상인데도 화면에는 "서비스에 연결할 수 없습니다"(503)가 떴다.

## 2. 원인

```
[처음]    gateway ─▶ DNS 에 "order-service" 를 물음 ─▶ IP 와 TTL 600초를 받아 기억
[재시작]  order-service ↔ stock-service IP 가 서로 바뀜
[그 뒤]   gateway ─▶ 기억한 예전 IP 로 보냄 ─▶ 503 (최대 10분)
```

## 3. 해결

`DnsCacheConfig` 가 gateway HTTP 클라이언트의 resolver 에 `cacheMaxTimeToLive(5s)` 를 건다. 값은 `gateway/src/main/resources/application.yml` 의 `services.dns-cache-ttl` 이다.

| 얻는 것 | 대가 |
|---|---|
| IP 가 바뀌어도 5초 안에 새로 찾는다 | Docker DNS 가 5초 넘게 멈추면 새 연결이 실패할 수 있다 |

라우트·계약·환경 변수·포트는 바뀌지 않았다.

## 4. 확인

로컬 compose 에서 주문·재고 서비스를 같이 끄고 순서를 바꿔 켜서 두 컨테이너의 IP 를 서로 바꿨다. 둘 다 healthy 가 된 시점부터 1초 간격으로 요청했다.

| | healthy 후 결과 |
|---|---|
| 수정 전 (1회) | 90초 동안 계속 503 (90초에서 측정 중단) |
| 수정 후 (2회) | 바로 200, 실패 0회 |

자동 테스트는 추가하지 않았다. 컨테이너 IP 를 바꿔야 재현된다.

## 5. 남은 것

에이전트 서비스에서 주문·재고 서비스로 가는 호출도 같은 시험에서 healthy 후 약 13초 동안 실패하다 저절로 복구됐다. 시간이 짧고 실패 항목은 재시도할 수 있어서 바꾸지 않았다.

> 컨테이너는 다시 켜면 IP 가 바뀐다. 이름으로 부르는 쪽은 DNS 를 오래 기억하지 않는다.
