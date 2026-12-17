# ADR-0025. Gateway 는 서비스 주소를 최대 5초만 기억

| 상태 | 날짜 | 분류 | 출처 |
|---|---|---|---|
| 채택 | 2026-12-16 | 운영 | 11 1장, 변경 이력 v0.11.7, PR #43 |

## 맥락

컨테이너를 껐다 켜면 IP 가 바뀔 수 있습니다. Docker DNS 는 TTL 을 600초로 알려 주고 Gateway 는 이를 따라, 서비스가 복구됐는데도 최대 10분 동안 예전 IP 로 연결해 503 이 났습니다(주문·재고 IP 를 맞바꿔 재현: 90초 넘게 503).

## 결정

- Gateway HTTP 클라이언트의 DNS 캐시를 최대 5초로 제한합니다(`services.dns-cache-ttl`).
- Nginx → Gateway 구간은 이미 10초마다 이름을 다시 찾습니다(PR #39).

## 검토한 대안

- 0초(캐시 안 함): 새 연결마다 조회하고 DNS 가 잠깐만 끊겨도 영향
- 30~60초: DNS 장애에 강하지만 시연 중 30초 넘는 503 은 복구 안 된 것처럼 보임
- `docker compose restart gateway`: 사람이 알아채고 해야 함
- compose 에서 IP 고정: 주소를 직접 관리해야 하고 서비스를 늘리기 어려움

## 결과와 대가

- 좋은 점: 같은 재현에서 healthy 직후 바로 200(2회)
- 대가: Docker DNS 가 5초 넘게 멈추면 새 연결 실패
- 남은 것: 에이전트 → 주문·재고 호출(JDK 기본 캐시)은 약 13초 뒤 스스로 회복, 고치지 않음

## 더 볼 곳

- [`DnsCacheConfig.java`](../../gateway/src/main/java/com/opstalk/gateway/route/DnsCacheConfig.java)
