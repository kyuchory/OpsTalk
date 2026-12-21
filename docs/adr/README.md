# 결정 기록 (ADR)

OpsTalk 을 만들면서 내린 주요 결정과 그 이유입니다. 각 기록은 **맥락 → 결정 → 검토한 대안 → 결과와 대가** 순서입니다.

> - 2026-12-17 에 [00 개요](../00-overview.md) 4장 결정 표(D1~D22), [변경 이력](../README.md#변경-이력), 각 문서의 구현 메모, PR 기록을 모아 다시 정리했습니다.
> - "검토한 대안"은 문서·PR 에 남아 있는 것만 적었습니다. 기록이 없으면 없다고 적었습니다.
> - 결정이 바뀌면 기록을 지우지 않고 상태를 바꾼 뒤, 새 기록에서 이전 번호를 가리킵니다.

| # | 결정 | 분류 | 상태 | 날짜 |
|---|---|---|---|---|
| [0001](0001-service-boundaries.md) | 서비스 경계와 스키마 분리 | 구조 | 채택 | 2026-12-01 |
| [0002](0002-events-for-state-rest-for-reads.md) | 상태 변경은 Kafka 이벤트, 현재 값 조회는 REST | 구조 | 채택 | 2026-12-01 |
| [0003](0003-choreography-saga.md) | Saga 는 코레오그래피 | 구조 | 채택 | 2026-12-01 |
| [0006](0006-readmodel-projection.md) | 목록·집계 조회는 readModel 프로젝터 | 구조 | 채택 | 2026-12-01 |
| [0013](0013-sse-for-async-results.md) | 비동기 결과와 채팅은 SSE | 구조 | 채택 | 2026-12-01 |
| [0016](0016-gateway-auth-jwt-cookie.md) | 인증은 Gateway 의 설정 계정 + JWT HttpOnly 쿠키 | 구조 | 채택 | 2026-12-03 |
| [0007](0007-one-item-per-order.md) | 1주문 = 1품목 | 도메인 | 채택 | 2026-12-01 |
| [0008](0008-stock-short-hold-and-ai-retry.md) | 재고 부족은 보류, 재처리는 AI 가 제안 | 도메인 | 채택 | 2026-12-01 |
| [0009](0009-cancel-before-shipping.md) | 취소는 출고 전까지 | 도메인 | 채택 | 2026-12-01 |
| [0004](0004-transactional-outbox.md) | 이벤트 발행은 Transactional Outbox | 신뢰성 | 채택 | 2026-12-01 |
| [0005](0005-inbox-dedup.md) | 이벤트 수신은 Inbox 중복 제거 + 상태 검사 | 신뢰성 | 채택 | 2026-12-01 |
| [0014](0014-idempotency-key-everywhere.md) | 모든 쓰기 API 에 Idempotency-Key | 신뢰성 | 채택 | 2026-12-03 |
| [0015](0015-concurrency-by-target.md) | 동시성 기법은 대상마다 다르게 | 신뢰성 | 채택 | 2026-12-03 |
| [0010](0010-ai-proposes-human-confirms.md) | AI 는 제안만, 실행은 운영자 확인 후 서비스 API 로 | AI | 채택 | 2026-12-01 |
| [0011](0011-openai-for-chat-and-embedding.md) | LLM 은 OpenAI (Claude 에서 변경) | AI | 채택 (처음 결정을 변경) | 2026-12-07 |
| [0012](0012-pgvector-rag.md) | 정책 검색은 pgvector, 유사도 기준 0.35 | AI | 채택 (기준값은 2026-12-07 측정으로 변경) | 2026-12-01 |
| [0023](0023-follow-up-selected-by-code.md) | 후속 제안: 재처리 주문은 코드가 고르고 LLM 은 문장만 | AI | 채택 | 2026-12-15 |
| [0020](0020-outbox-inbox-jdbc.md) | Outbox·Inbox 는 JPA 엔티티 없이 JDBC | 구현 | 채택 | 2026-12-04 |
| [0021](0021-seed-stock-through-receive.md) | 초기 재고는 SQL 시드가 아니라 입고 로직으로 | 구현 | 채택 | 2026-12-04 |
| [0022](0022-chatmodel-streaming.md) | 채팅 스트리밍은 ChatClient 대신 ChatModel 직접 호출 | 구현 | 채택 | 2026-12-09 |
| [0017](0017-gradle-monorepo-common.md) | Gradle 멀티 모듈 단일 저장소 + common 모듈 | 개발 방식 | 채택 | 2026-12-03 |
| [0018](0018-vertical-split-two-people.md) | 2인 세로 분담: 주문 축과 재고 축 | 개발 방식 | 채택 | 2026-12-03 |
| [0019](0019-contract-tests.md) | 계약은 문서 예시를 읽는 테스트로 고정 | 개발 방식 | 채택 | 2026-12-04 |
| [0024](0024-keep-kafka-data.md) | Kafka 데이터는 볼륨에 보관 | 운영 | 채택 | 2026-12-16 |
| [0025](0025-gateway-dns-cache-5s.md) | Gateway 는 서비스 주소를 최대 5초만 기억 | 운영 | 채택 | 2026-12-16 |
| [0026](0026-demo-reset-keeps-policies.md) | 시연 초기화는 정책 문서와 임베딩을 남김 | 운영 | 채택 | 2026-12-16 |
| [0027](0027-metrics-prometheus-grafana.md) | 성능 지표는 Micrometer → Prometheus → Grafana | 운영 | 채택 | 2026-12-21 |

## 새 결정 기록 쓰기

1. 다음 번호로 `NNNN-짧은-영문-이름.md` 를 만들고, 기존 기록과 같은 목차를 씁니다.
2. 이 목록에 한 줄을 추가하고, 결정이 00 4장 표에 해당하면 표도 같이 고칩니다.
3. [docs/README](../README.md) 변경 이력에 한 줄을 남깁니다.
