# 패키지 안내서

> 코드 파일을 열었을 때 "이 파일은 무엇이고, 어느 패키지에서 무슨 역할을 하는가"를 찾아보는 사전이다. 처음부터 끝까지 읽는 글이 아니다. 흐름과 규칙은 [서비스 안내서](../services/README.md)가 맡고, 패키지 규칙의 원본은 [14 코드 컨벤션](../../14-code-convention.md) 1장이다.
>
> 기준: 2026-12-17 develop · 모듈 9개, 파일 307개 · 의존 화살표는 실제 `import` 를 세어 그렸다 · 그림 원본은 [diagrams/src](../../diagrams/src/)

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 모듈끼리 코드로 이어지는가? | 아니다. 실행 모듈은 모두 `common` 하나에만 의존하고, 서로는 HTTP·Kafka 로만 이어진다 | 1장 |
| 서비스 안의 패키지는 어떻게 나뉘는가? | `api` · `application` · `domain` · `infra` · `config` 다섯 개이다 | 2장 |
| 규칙과 다른 방향의 `import` 는 왜 있는가? | 세 가지가 있고, 모두 의도된 것이다 | 2.1 |
| 내가 연 파일의 설명은 어디 있는가? | 모듈별 문서 9장 중 하나에 있다 | 4장 |

### 핵심 규칙

**1. 실행 모듈끼리는 코드 의존이 없다.**

공통 장치와 이벤트 계약은 `common` 에만 두고, 실행 모듈은 서로를 `import` 하지 않는다. 한 서비스의 클래스를 다른 서비스가 가져다 쓰면 배포를 따로 할 수 없게 된다. <!-- 확인 필요: 추론으로 추가 -->

**2. 의존은 바깥 계층에서 안쪽 계층으로만 흐른다.**

`api` → `application` → `domain` 순서이고, `infra` 는 `domain` 을 쓴다. 예외는 2.1 의 세 가지뿐이다.

**3. 문서 표와 코드 파일은 스크립트로 맞춘다.**

파일을 추가·삭제·이름 변경했으면 `scripts/check-package-docs.py` 를 돌린다. CI 에는 넣지 않았다.

### 전체 그림

![모듈 의존](../../diagrams/module-deps.png)

| 모듈 | 나누는 기준 | 문서 |
|---|---|---|
| 주문·재고·알림 서비스, readModel 프로젝터 | 계층별 (2장) | 4장 표 |
| `common`, `agent-service`, `gateway`, `simulator`, `frontend/src` | 장치·기능·역할별 (3장) | 4장 표 |

> 그림은 Gradle 모듈의 의존만 보여 준다. HTTP·Kafka 로 이어지는 방향은 [전체 안내서 3장](../README.md#3-서비스끼리-주고받는-방법)에 있다.

## 1. 모듈 의존

Gradle 모듈은 `common` 과 실행 모듈 7개이다.

| 사실 | 근거 |
|---|---|
| 실행 모듈은 모두 `common` 하나에만 의존한다 | 루트 `build.gradle` 이 일괄 지정한다 |
| 실행 모듈끼리는 코드 의존이 없다 | 서로 HTTP·Kafka 로만 이어진다 |
| 서비스 테스트는 공통 이벤트 픽스처(`EventFixtures`)를 쓴다 | `testFixtures(project(':common'))` |
| `frontend/` 는 Gradle 모듈이 아니다 | Gateway 의 `/api/**` 로만 서버와 이어진다 |

## 2. 서비스 안의 계층 규칙

주문·재고·알림 서비스는 패키지 5개로 나눈다. readModel 프로젝터는 같은 규칙으로 `application` · `infra` 두 개만 둔다.

![서비스 안의 계층 규칙](../../diagrams/layer-rule.png)

| 패키지 | 들어가는 것 | 대표 예 |
|---|---|---|
| `api/` | Controller, 요청·응답 DTO (`request/`, `response/`) | `OrderController`, `OrderResponse` |
| `application/` | `@Transactional` 서비스, Kafka 리스너, 서비스 입출력 record (`view/`) | `OrderCommandService`, `OrderSagaListener` |
| `domain/` | 엔티티, enum, 업무 예외 (`exception/`) | `Order`, `OrderBusyException` |
| `infra/` | Repository, 잠금 구현, 스케줄러 | `OrderRepository`, `OrderTimeoutScheduler` |
| `config/` | `@Configuration`, `@ConfigurationProperties` | `ClockConfig` |

> 그림은 화살표 방향만 보여 준다. 규칙의 이유와 전체 목록의 원본은 [14 코드 컨벤션 1.1](../../14-code-convention.md)이다.

### 2.1 규칙과 다른 방향 세 가지

`import` 를 세어 보면 규칙과 다른 방향이 세 가지 있다. 모두 의도된 것이다.

| 방향 | 왜 생기는가 | 지키는 선 |
|---|---|---|
| `infra` → `application` | 스케줄러가 `application` 서비스를 부른다 (그림의 점선) | 스케줄러는 깨우기만 하고, 트랜잭션은 서비스가 연다 |
| `api` → `domain` | 응답 DTO 가 enum 을 쓰거나, 엔티티를 받아 DTO 로 바꾸는 `from()` 이 있다 | 엔티티를 그대로 응답하지 않는다 |
| `domain` → `common.web` | 업무 예외가 공통 `BusinessException`·`ErrorCode` 를 상속하고 쓴다 | 다른 `common` 장치는 쓰지 않는다 <!-- 확인 필요: 추론으로 추가 --> |

> 위 세 가지 밖의 역방향 `import` 는 규칙 위반이다.

## 3. 다른 모양을 쓰는 모듈

모듈 5개는 계층 대신 다른 기준으로 나눈다.

| 모듈 | 나누는 기준 | 패키지 | 이유 |
|---|---|---|---|
| `common` | 장치별 | `event`, `outbox`, `inbox`, `idempotency`, `web`, `kafka`, `trace` | 서비스가 필요한 장치만 골라 쓰고, 자동 설정으로 붙는다 |
| `agent-service` | 기능별 | `chat`, `tools`, `action`, `client`, `conversation`, `rag`, `readmodel`, `api`, `config` | 대화·도구·카드 실행이 서로 다른 흐름이고, 두 사람이 패키지 단위로 나눠 맡는다 ([14 1.2](../../14-code-convention.md#12-기능별로-나누는-모듈)) |
| `gateway` | 역할별 | `auth`, `route`, `web` | 업무 로직이 없고 필터·라우팅만 있다 |
| `simulator` | 역할별 | `api`, `burst`, `client` | 주문 생성 루프 하나뿐이다 |
| `frontend/src` | 폴더별 | `views`, `components`, `stores`, `sse`, `api`, `router`, `utils` | Vue 관례이다. 의존은 views → components → stores → sse → api 이다 |

## 4. 모듈별 문서

문서 9장이다. 파일 수는 `src/main` 기준이며 테스트를 뺐고, 프론트는 `.ts`·`.vue` 만 센다.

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

> common·재고·에이전트·Gateway·시뮬레이터 문서는 코드를 읽고 정리한 것이라 담당자 확인이 필요하다.

### 4.1 각 문서의 모양

모든 모듈 문서는 같은 순서를 따른다.

| 순서 | 부분 | 담는 것 |
|---|---|---|
| 0 | 한눈에 보기 | 이 문서가 답하는 질문, 핵심 규칙, 패키지 그림과 패키지별 "하는 일 / 하지 않는 일" 표 |
| 1~ | 패키지별 장 | 파일 수, 파일 표(이름 · 종류 · 하는 일), 표로 다 못 쓰는 규칙은 굵은 문장으로 시작하는 문단 |
| 끝 | 더 보기 | 서비스 안내서와 원본 문서 링크 |

> 비슷한 파일이 여럿이면 (응답 DTO, 예외 등) `api/response/` (6) 처럼 폴더와 개수로 묶어 한 줄에 쓴다. 이 형식이어야 스크립트가 개수를 검사한다.

## 5. 코드와 맞추기

파일을 추가·삭제·이름 변경했으면 아래 스크립트로 문서와 코드가 어긋난 곳을 찾는다.

```bash
python3 scripts/check-package-docs.py
```

스크립트는 세 가지를 알려 준다.

| 표시 | 뜻 | 할 일 |
|---|---|---|
| 빠짐 | 코드에는 있는데 문서 표에 이름이 없는 파일 | 표에 추가하거나, 묶음 행의 폴더 아래로 옮긴다 |
| 깨진 링크 | 문서가 링크한 코드 파일이 없다 | 지웠거나 옮긴 파일이면 문서에서도 고친다 |
| 개수 불일치 | 묶음 행 `api/response/` (6) 의 개수가 실제 폴더 파일 수와 다르다 | 개수와 이름 목록을 고친다 |

> CI 에는 넣지 않았다. 문서를 고친 PR 에서 손으로 돌린다.
