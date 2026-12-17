# ADR-0024. Kafka 데이터는 볼륨에 보관

| 상태 | 날짜 | 분류 | 출처 |
|---|---|---|---|
| 채택 | 2026-12-16 | 운영 | 11 1~3장, 변경 이력 v0.11.3, PR #39 |

## 맥락

`docker compose down` 을 하면 Kafka 컨테이너와 함께 이벤트·컨슈머 오프셋이 사라졌습니다. DB 의 `processed_events` 는 남아 있어 상태가 어긋날 수 있었습니다(28 에서 재현: down 전 0건, 보관 후 3건 유지).

## 결정

- Kafka 로그 디렉터리를 `kafkadata` 볼륨에 둡니다. 데이터를 지우려면 `down -v` 로 DB 와 함께 지웁니다.

## 검토한 대안

- 보관하지 않음: down 할 때마다 이벤트 유실

## 결과와 대가

- 좋은 점: 재시작해도 밀린 이벤트와 오프셋이 그대로
- 대가: 깨끗이 시작하려면 볼륨을 지우거나 시연 초기화 스크립트를 써야 함([ADR-0026](0026-demo-reset-keeps-policies.md))

## 더 볼 곳

- [`docker-compose.yml`](../../infra/docker-compose.yml)
- [11 1장](../11-infra-local.md)
