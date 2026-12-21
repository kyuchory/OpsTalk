# gateway 패키지

> Gateway 의 패키지 3개와 파일 12개가 각각 무슨 일을 하는지 정리한 문서이다. 파일을 열었을 때 찾아보는 사전 역할을 하며, 흐름과 규칙은 [Gateway 안내서](../services/gateway.md)가 맡는다.
>
> 경로 기준: `gateway/src/main/java/com/opstalk/gateway/` · 파일 12개 · 담당 사람 2 (코드를 읽고 정리했으며, 담당자 확인이 필요하다)

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 요청은 어떻게 인증되는가? | `AuthenticationWebFilter` 가 `ACCESS_TOKEN` 쿠키의 JWT 를 검증하고, 운영자 ID 를 `X-Operator-Id` 로 넣어 넘긴다 | 1장 |
| 라우팅 표는 어디 있는가? | 코드가 아니라 `src/main/resources/application.yml` 에 있다 | 0장 전체 그림 |
| 컨테이너를 다시 띄운 뒤 왜 503 이 나지 않는가? | 서비스 주소 캐시 시간을 짧게 제한한다 | 2장 |
| Gateway 에서 난 에러는 어떤 모양인가? | 서비스와 같은 06 1.3 형식이다 | 3장 |

### 핵심 규칙

**1. 밖에서 온 `X-Operator-Id` 는 무조건 지운다.**

서비스는 이 헤더를 믿고 운영자를 판단한다. 지우지 않으면 브라우저가 헤더를 직접 넣어 다른 운영자로 위장할 수 있다.

**2. 인증 실패 이유는 구분하지 않는다.**

JWT 가 없든 틀리든 모두 401 이고, 로그인 실패도 아이디와 비밀번호 중 어느 쪽이 틀렸는지 알려 주지 않는다. 이유를 알려 주면 계정이 있는지를 밖에서 알아낼 수 있다. <!-- 확인 필요: 추론으로 추가 -->

**3. 서블릿 공통 처리를 WebFlux 로 다시 한다.**

Spring Cloud Gateway 는 **WebFlux** 라서 `common.web` 의 필터·예외 처리기가 붙지 않는다. 그래서 traceId 와 에러 형식을 이 모듈의 `web/` 이 다시 맡는다.

### 전체 그림

파일이 12개라 그림 없이 흐름도와 표로 본다. 요청 하나는 아래 순서로 지나간다.

```
[모든 요청]   TraceIdWebFilter ─▶ AuthenticationWebFilter ─▶ application.yml 라우팅 (StripPrefix=1) ─▶ 서비스
[로그인 API]  TraceIdWebFilter ─▶ AuthenticationWebFilter (공개 경로) ─▶ AuthController
[에러]        어느 단계든 ─▶ GatewayErrorHandler / ErrorResponseWriter ─▶ 06 1.3 형식 JSON
```

| 패키지 | 하는 일 | 하지 않는 일 | 의존하는 곳 (`import`) |
|---|---|---|---|
| `auth` | 로그인·로그아웃·내 정보, 모든 요청의 JWT 인증 | 업무 권한 판단 | `web`, `common.web` |
| `route` | 서비스 주소 캐시 시간 | 라우팅 표 (yml 이 한다) | 없음 |
| `web` | traceId, 에러 응답 형식 | 인증 | `common.web`(`ErrorCode`, `ErrorResponse`), `common.trace` |

> 라우팅은 `/api/orders/**` → 주문처럼 경로별로 나뉘고, 모든 경로에 `StripPrefix=1` 을 걸어 `/api` 를 떼고 넘긴다. 경로표는 [Gateway 안내서](../services/gateway.md)에 있다.

## 1. `auth/` — 로그인과 인증

파일 7개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`AuthenticationWebFilter`](../../../gateway/src/main/java/com/opstalk/gateway/auth/AuthenticationWebFilter.java) | Component (WebFilter) | 모든 요청을 인증한다 (아래 흐름) |
| [`AuthController`](../../../gateway/src/main/java/com/opstalk/gateway/auth/AuthController.java) | Controller | `/api/auth/login`·`logout`·`me`. Gateway 가 직접 처리하고 서비스로 넘기지 않는다. 로그인하면 HttpOnly 쿠키 `ACCESS_TOKEN` 을 발급한다 |
| [`JwtTokens`](../../../gateway/src/main/java/com/opstalk/gateway/auth/JwtTokens.java) | Component | HS256 JWT 발급·검증 (`sub` = 운영자 ID, `name` = 이름). 검증에 실패하면 빈 값을 돌려준다 |
| [`OperatorAccounts`](../../../gateway/src/main/java/com/opstalk/gateway/auth/OperatorAccounts.java) | Component | 설정 파일의 운영자 계정으로 아이디·비밀번호(bcrypt)를 확인한다 |
| [`AuthProperties`](../../../gateway/src/main/java/com/opstalk/gateway/auth/AuthProperties.java) | Properties | JWT 서명 키·유효 기간, 쿠키 `Secure` 여부, 운영자 계정 목록. 비밀번호는 `{bcrypt}` 해시만 둔다 |
| [`LoginOperator`](../../../gateway/src/main/java/com/opstalk/gateway/auth/LoginOperator.java) | record | 로그인한 운영자. `/api/auth/me` 응답이자 JWT 에 담기는 값이다 |
| [`LoginFailedException`](../../../gateway/src/main/java/com/opstalk/gateway/auth/LoginFailedException.java) | Exception | 401 `LOGIN_FAILED` |

`AuthenticationWebFilter` 는 네 단계를 따른다.

```
① 밖에서 온 X-Operator-Id 를 지운다
② 공개 경로면 통과 (/api/auth/login·logout, /api/health, /actuator/**)
③ ACCESS_TOKEN 쿠키의 JWT 검증 ─▶ 없거나 틀리면 401
④ JWT 의 운영자 ID 를 X-Operator-Id 로 넣어 서비스로 넘긴다
```

> 인증 규칙의 원본은 [06 1.2·2장](../../06-api-spec.md)이고, 결정 이유는 [ADR-0016](../../adr/0016-gateway-auth-jwt-cookie.md)에 있다.

## 2. `route/` — 서비스 주소 캐시

파일 1개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`DnsCacheConfig`](../../../gateway/src/main/java/com/opstalk/gateway/route/DnsCacheConfig.java) | Config | 서비스 주소(DNS)를 기억하는 시간을 짧게 제한한다 |

**Docker DNS 의 TTL(600초)을 그대로 따르지 않는다.** 따르면 컨테이너를 다시 띄워 IP 가 바뀐 뒤 최대 10분 동안 503 이 난다 ([ADR-0025](../../adr/0025-gateway-dns-cache-5s.md)).

## 3. `web/` — traceId 와 에러 형식

파일 3개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`TraceIdWebFilter`](../../../gateway/src/main/java/com/opstalk/gateway/web/TraceIdWebFilter.java) | Component (WebFilter) | 요청마다 traceId 를 정해 서비스로 넘기고 응답 헤더에도 싣는다. 들어온 `X-Trace-Id` 가 형식에 맞으면 이어 쓴다. 요청이 끝나면 접근 로그 한 줄을 남긴다 |
| [`GatewayErrorHandler`](../../../gateway/src/main/java/com/opstalk/gateway/web/GatewayErrorHandler.java) | Component | Gateway 의 모든 에러를 06 1.3 형식으로 바꾼다 (아래 표) |
| [`ErrorResponseWriter`](../../../gateway/src/main/java/com/opstalk/gateway/web/ErrorResponseWriter.java) | Component | Gateway 에서 바로 돌려주는 에러(인증 실패 등)를 서비스와 같은 JSON 으로 쓴다 |

| 에러 | 응답 코드 |
|---|---|
| 업무 예외 | 그 예외의 코드 |
| 없는 경로 등 | 상태에 맞는 코드 |
| 서비스 연결 실패 | 503 |

## 4. 진입점

파일 1개이다.

| 파일 | 종류 | 하는 일 |
|---|---|---|
| [`GatewayApplication`](../../../gateway/src/main/java/com/opstalk/gateway/GatewayApplication.java) | class | Spring Boot 진입점. `Clock` 빈도 여기서 등록한다 |

## 더 보기

[Gateway 안내서](../services/gateway.md) · [패키지 안내서](README.md) · [06 1·2장](../../06-api-spec.md) · [11 로컬 인프라](../../11-infra-local.md)
