# 패키지 안내서

> 코드 파일을 열었을 때 **"이 파일은 무엇이고, 어느 패키지에서 무슨 역할을 하나"**를 찾아보는 사전입니다. 처음부터 끝까지 읽는 글이 아닙니다.
> 흐름과 규칙은 [서비스 안내서](../services/README.md)에, 패키지 규칙의 원본은 [14 코드 컨벤션](../../14-code-convention.md) 1장에 있습니다.
>
> 기준: 2026-12-17 develop · 의존 화살표는 실제 `import` 를 세어 그렸습니다 · 그림 원본은 [diagrams/src](../../diagrams/src/)

## 1. 모듈 의존

![모듈 의존](../../diagrams/module-deps.png)

- Gradle 모듈은 `common` 과 실행 모듈 7개입니다. 실행 모듈은 **모두 `common` 하나에만** 의존합니다 (루트 `build.gradle` 이 일괄 지정).
- 실행 모듈끼리는 코드 의존이 없습니다. 서로 HTTP·Kafka 로만 이어집니다 ([전체 안내서 3장](../README.md#3-서비스끼리-주고받는-방법)).
- 서비스 테스트는 `testFixtures(project(':common'))` 으로 공통 이벤트 픽스처(`EventFixtures`)를 씁니다.
- `frontend/` 는 Gradle 모듈이 아니며, Gateway 의 `/api/**` 로만 서버와 이어집니다.

## 2. 서비스 안의 계층 규칙

![서비스 안의 계층 규칙](../../diagrams/layer-rule.png)

주문·재고·알림 서비스는 `api` · `application` · `domain` · `infra` · `config` 다섯 패키지로 나눕니다. readModel 프로젝터는 같은 규칙으로 `application` · `infra` 두 개만 둡니다.

| 패키지 | 들어가는 것 | 대표 예 |
|---|---|---|
| `api/` | Controller, 요청·응답 DTO (`request/`, `response/`) | `OrderController`, `OrderResponse` |
| `application/` | `@Transactional` 서비스, Kafka 리스너, 서비스 입출력 record (`view/`) | `OrderCommandService`, `OrderSagaListener` |
| `domain/` | 엔티티, enum, 업무 예외 (`exception/`) | `Order`, `OrderBusyException` |
| `infra/` | Repository, 잠금 구현, 스케줄러 | `OrderRepository`, `OrderTimeoutScheduler` |
| `config/` | `@Configuration`, `@ConfigurationProperties` | `ClockConfig` |

`import` 를 세어 보면 규칙과 다른 방향이 세 가지 있는데, 모두 의도된 것입니다.
- **`infra` → `application`**: 스케줄러가 `application` 서비스를 부릅니다 (그림의 점선). 스케줄러는 트리거일 뿐이고 트랜잭션은 서비스가 엽니다.
- **`api` → `domain`**: 응답 DTO 가 enum 을 쓰거나, 엔티티를 받아 DTO 로 바꾸는 `from()` 이 있습니다. 엔티티를 그대로 응답하지는 않습니다.
- **`domain` → `common.web`**: 업무 예외가 공통 `BusinessException`·`ErrorCode` 를 상속하고 씁니다.

규칙의 이유와 전체 목록은 [14 코드 컨벤션 1.1](../../14-code-convention.md)에 있습니다.

## 3. 다른 모양을 쓰는 모듈

| 모듈 | 나누는 기준 | 이유 |
|---|---|---|
| `common` | 장치별 (`event`, `outbox`, `inbox`, `idempotency`, `web`, `kafka`, `trace`) | 서비스가 필요한 장치만 골라 쓰고, 서비스 자동 설정으로 붙음 |
| `agent-service` | 기능별 (`chat`, `tools`, `action`, `client`, `conversation`, `rag`, `readmodel`, `api`, `config`) | 대화·도구·카드 실행이 서로 다른 흐름이고, 두 사람이 패키지 단위로 나눠 맡음 ([14 1.2](../../14-code-convention.md#12-기능별로-나누는-모듈)) |
| `gateway` | 역할별 (`auth`, `route`, `web`) | 업무 로직이 없고 필터·라우팅만 있음 |
| `simulator` | 역할별 (`api`, `burst`, `client`) | 주문 생성 루프 하나뿐 |
| `frontend/src` | 폴더별 (`views`, `components`, `stores`, `sse`, `api`, `router`, `utils`) | Vue 관례. 의존은 views → components → stores → sse → api |

## 4. 모듈별 문서

| 문서 | 대상 | 파일 수 | 담당 |
|---|---|---|---|
| [order.md](order.md) | `order-service` | 37 | 사람 1 |
| [notification.md](notification.md) | `notification-service` | 17 | 사람 1 |
| [readmodel.md](readmodel.md) | `readmodel-projector` | 6 | 사람 1 |
| [frontend.md](frontend.md) | `frontend/src` | 44 | 사람 1·2 |
| [common.md](common.md) | `common` | 55 | 공동 |
| [stock.md](stock.md) | `stock-service` | 32 | 사람 2 |
| [agent.md](agent.md) | `agent-service` | 91 | 사람 1·2 |
| [gateway.md](gateway.md) | `gateway` | 12 | 사람 2 |
| [simulator.md](simulator.md) | `simulator` | 13 | 사람 2 |

파일 수는 `src/main` 기준입니다 (테스트 제외, 프론트는 `.ts`·`.vue`).

common·재고·에이전트·Gateway·시뮬레이터 문서는 코드를 읽고 정리한 것이라 담당자 확인이 필요합니다.

### 각 문서의 모양

1. **한눈에**: 패키지 그림 (패키지 상자 안에 파일, 화살표는 `import`)
2. **패키지별 절**: 역할 한 줄, 의존하는 곳, 파일 표(이름 · 종류 · 설명)
3. 비슷한 파일이 여럿이면 (응답 DTO, 예외 등) `api/response/` 처럼 폴더로 묶어 한 줄에 씁니다

## 5. 코드와 맞추기

파일을 추가·삭제·이름 변경했으면 아래 스크립트로 문서에 빠진 파일을 찾습니다. CI 에는 넣지 않았습니다.

```bash
python3 scripts/check-package-docs.py
```

- **빠짐**: 코드에는 있는데 문서 표에 이름이 없는 파일 → 표에 추가하거나, 묶음 행의 폴더 아래로 옮깁니다
- **확인**: 문서에 백틱으로 쓴 클래스 이름이 이 모듈에 없음 → 지운 파일이면 문서에서도 지웁니다 (다른 모듈의 클래스를 가리킨 것이면 무시)
