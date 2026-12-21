# ADR-0019. 계약은 문서 예시를 읽는 테스트로 고정

| 상태 | 날짜 | 분류 | 출처 |
|---|---|---|---|
| 채택 | 2026-12-04 | 개발 방식 | 04 9장, 변경 이력 v0.5.0 |

## 맥락

이벤트(04)와 API(06) 계약을 문서와 코드에 따로 적으면 금방 어긋납니다. 어긋나도 서로 다른 사람의 코드라 늦게 발견됩니다.

## 결정

- 계약 테스트가 **문서의 예시 JSON 을 직접 읽어** 코드의 record·enum 과 비교합니다(`EventContractTest`, `ErrorCodeContractTest`, `ActionCardContractTest`).
- 페이로드 enum 은 `common/event/type` 에 두고 서비스 domain 도 그대로 씁니다. 리스너는 `ConsumerRecord` 로 받습니다.

## 검토한 대안

- 문서만 두고 리뷰로 맞춤: 어긋나도 빌드가 통과함

## 결과와 대가

- 좋은 점: 문서를 고치고 코드를 안 고치면(또는 반대) 빌드가 실패
- 대가: 문서 예시의 형식이 테스트가 읽을 수 있게 정해져 있어야 함

## 더 볼 곳

- [`EventContractTest.java`](../../common/src/test/java/com/opstalk/common/event/EventContractTest.java)
- [04 9장](../04-event-contract.md)
