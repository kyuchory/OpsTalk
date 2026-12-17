# gateway 패키지

> Gateway 의 모든 패키지와 파일입니다. 흐름과 규칙은 [Gateway 안내서](../services/gateway.md)에 있습니다.
>
> 경로 기준: `gateway/src/main/java/com/opstalk/gateway/` · 파일 12개 · 담당 사람 2 (코드를 읽고 정리함, 담당자 확인 필요)

## 1. 한눈에

파일이 12개라 그림 없이 표로 봅니다. Spring Cloud Gateway(**WebFlux**)라 다른 서비스와 달리 서블릿 공통 처리(`common.web` 의 필터·예외 처리기)가 붙지 않고, 같은 일을 이 모듈이 WebFlux 로 다시 합니다.

| 패키지 | 하는 일 | 의존하는 곳 (`import`) |
|---|---|---|
| `auth` | 로그인·로그아웃·내 정보, 모든 요청의 JWT 인증 | `web`, `common.web` |
| `route` | 서비스 주소 캐시 시간 | 없음 |
| `web` | traceId, 에러 응답 형식 | `common.web`(`ErrorCode`, `ErrorResponse`), `common.trace` |

**라우팅 표는 코드가 아니라 `src/main/resources/application.yml` 에 있습니다** (`/api/orders/**` → 주문 등, 모든 경로에 `StripPrefix=1` 로 `/api` 를 떼고 넘김). 경로표는 [Gateway 안내서](../services/gateway.md)에 있습니다.

## 2. `auth/` — 로그인과 인증

| 파일 | 종류 | 설명 |
|---|---|---|
| [`AuthenticationWebFilter`](../../../gateway/src/main/java/com/opstalk/gateway/auth/AuthenticationWebFilter.java) | Component (WebFilter) | 모든 요청의 인증: ① 밖에서 온 `X-Operator-Id` 를 무조건 지움(위조 방지) ② 공개 경로(`/api/auth/login`·`logout`, `/api/health`, `/actuator/**`)면 통과 ③ `ACCESS_TOKEN` 쿠키의 JWT 검증, 없거나 틀리면 401 ④ JWT 의 운영자 ID 를 `X-Operator-Id` 로 넣어 서비스로 |
| [`AuthController`](../../../gateway/src/main/java/com/opstalk/gateway/auth/AuthController.java) | Controller | `/api/auth/login`·`logout`·`me`. Gateway 가 직접 처리하고 서비스로 넘기지 않음. 로그인하면 HttpOnly 쿠키 `ACCESS_TOKEN` 발급 |
| [`JwtTokens`](../../../gateway/src/main/java/com/opstalk/gateway/auth/JwtTokens.java) | Component | HS256 JWT 발급·검증(`sub` = 운영자 ID, `name` = 이름). 검증 실패 이유는 구분하지 않고 빈 값 → 모두 401 |
| [`OperatorAccounts`](../../../gateway/src/main/java/com/opstalk/gateway/auth/OperatorAccounts.java) | Component | 설정 파일의 운영자 계정으로 아이디·비밀번호(bcrypt) 확인 |
| [`AuthProperties`](../../../gateway/src/main/java/com/opstalk/gateway/auth/AuthProperties.java) | Properties | JWT 서명 키·유효 기간, 쿠키 `Secure` 여부, 운영자 계정 목록(비밀번호는 `{bcrypt}` 해시만) |
| [`LoginOperator`](../../../gateway/src/main/java/com/opstalk/gateway/auth/LoginOperator.java) | record | 로그인한 운영자. `/api/auth/me` 응답이자 JWT 에 담기는 값 |
| [`LoginFailedException`](../../../gateway/src/main/java/com/opstalk/gateway/auth/LoginFailedException.java) | Exception | 401 `LOGIN_FAILED`. 아이디와 비밀번호 중 어느 쪽이 틀렸는지 알려 주지 않음 |

인증 규칙은 [06 1.2·2장](../../06-api-spec.md), 결정 이유는 [ADR-0016](../../adr/0016-gateway-auth-jwt-cookie.md) 에 있습니다.

## 3. `route/` — 서비스 주소 캐시

| 파일 | 종류 | 설명 |
|---|---|---|
| [`DnsCacheConfig`](../../../gateway/src/main/java/com/opstalk/gateway/route/DnsCacheConfig.java) | Config | 서비스 주소(DNS)를 기억하는 시간을 짧게 제한. Docker DNS 의 TTL(600초)을 따르면 컨테이너를 다시 띄워 IP 가 바뀐 뒤 최대 10분 동안 503 이 나기 때문 ([ADR-0025](../../adr/0025-gateway-dns-cache-5s.md)) |

## 4. `web/` — traceId 와 에러 형식

| 파일 | 종류 | 설명 |
|---|---|---|
| [`TraceIdWebFilter`](../../../gateway/src/main/java/com/opstalk/gateway/web/TraceIdWebFilter.java) | Component (WebFilter) | 요청마다 traceId 를 정해 서비스로 넘기고 응답 헤더에도 실음. 들어온 `X-Trace-Id` 가 형식에 맞으면 이어 씀. 요청이 끝나면 접근 로그 한 줄 |
| [`GatewayErrorHandler`](../../../gateway/src/main/java/com/opstalk/gateway/web/GatewayErrorHandler.java) | Component | Gateway 의 모든 에러를 06 1.3 형식으로: 업무 예외는 그 코드, 없는 경로는 상태에 맞는 코드, 서비스 연결 실패는 503 |
| [`ErrorResponseWriter`](../../../gateway/src/main/java/com/opstalk/gateway/web/ErrorResponseWriter.java) | Component | Gateway 에서 바로 돌려주는 에러(인증 실패 등)를 서비스와 같은 JSON 으로 씀 |

## 5. 진입점

| 파일 | 종류 | 설명 |
|---|---|---|
| [`GatewayApplication`](../../../gateway/src/main/java/com/opstalk/gateway/GatewayApplication.java) | class | Spring Boot 진입점, `Clock` 빈 |

## 더 보기

[Gateway 안내서](../services/gateway.md) · [패키지 안내서](README.md) · [06 1·2장](../../06-api-spec.md) · [11 로컬 인프라](../../11-infra-local.md)
