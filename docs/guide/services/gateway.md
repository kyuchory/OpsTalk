# API Gateway (gateway)

> Gateway 의 흐름과 규칙을 정리한 문서이다. Gateway 는 화면이 부르는 **유일한 입구**이다. 로그인해서 JWT 쿠키를 주고, 요청마다 쿠키를 검증해 운영자 ID 를 헤더로 바꾼 뒤, 경로에 따라 서비스로 넘긴다. 서비스들은 인증을 하지 않고 이 헤더만 믿는다.
>
> 포트 8080 · DB 없음 · Spring Cloud Gateway (WebFlux) · 담당 신규철 · 기준 2026-12-17 develop (코드를 읽고 정리했다)

## 0. 한눈에 보기

### 이 문서가 답하는 질문

| 질문 | 한 줄 답 | 자세히 |
|---|---|---|
| 요청 하나는 Gateway 에서 무엇을 거치는가? | traceId 필터 → 인증 필터 → 경로별 전달, 세 단계이다 | 2장 |
| 어느 경로가 어느 서비스로 가는가? | 경로 6줄이 서비스 5개와 Gateway 자신으로 나뉜다 | 3장 |
| 로그인은 어떻게 유지되는가? | HttpOnly 쿠키 `ACCESS_TOKEN` 에 8시간짜리 JWT 를 담는다 | 4장 |
| 서비스를 다시 켠 뒤 왜 503 이 계속되지 않는가? | 서비스 주소를 5초만 기억한다 | 5장 |

### 핵심 규칙

**1. 밖에서 온 `X-Operator-Id` 는 무조건 지운다.**

서비스는 이 헤더를 Gateway 가 넣은 값으로만 믿는다. 지우지 않으면 위조할 수 있다. 서비스 포트를 밖에 열지 않는 것이 전제이다.

**2. 토큰 쿠키는 서비스로 넘기지 않는다.**

서비스가 토큰을 볼 이유가 없다.

**3. 모든 오류는 서비스와 같은 공통 형식이다.**

화면이 `ApiError` 하나로 처리한다 ([06 1.3](../../06-api-spec.md)).

### 전체 그림

```
[일반 요청]  TraceIdWebFilter ─▶ AuthenticationWebFilter ─▶ application.yml routes (StripPrefix=1) ─▶ 서비스
[로그인]     TraceIdWebFilter ─▶ AuthenticationWebFilter (공개 경로) ─▶ AuthController
[오류]       어느 단계든 ─▶ GatewayErrorHandler ─▶ 공통 형식 (연결 실패는 503)
```

> 그림은 2장에 있다.

## 1. 하는 일과 하지 않는 일

하는 일 5가지와 하지 않는 일 3가지이다.

| 하는 일 | 하지 않는 일 |
|---|---|
| 로그인·로그아웃·내 정보 (`/api/auth/*`) | 회원 관리 (운영자 계정은 설정 파일에) |
| JWT 쿠키 검증 → `X-Operator-Id` 헤더 | 권한 구분 (로그인한 운영자는 모두 같은 권한) |
| `/api/**` 를 서비스로 전달 (`/api` 를 떼고) | 업무 로직 |
| traceId 발급·전달, 접근 로그 | |
| 서비스가 꺼졌을 때 공통 형식의 503 | |

## 2. 요청 처리

> 모든 패키지와 파일의 설명은 [패키지 안내서 · gateway](../packages/gateway.md)에 있다.

요청은 순서가 있는 단계 3개를 거치고, 그 밖에 따로 도는 파일이 3개 있다.

![Gateway 요청 처리](../../diagrams/gateway-flow.png)

경로 기준: `gateway/src/main/java/com/opstalk/gateway/`

| 순서 | 파일 | 하는 일 |
|---|---|---|
| 1 | [web/TraceIdWebFilter.java](../../../gateway/src/main/java/com/opstalk/gateway/web/TraceIdWebFilter.java) | 들어온 `X-Trace-Id` 가 형식에 맞으면 이어 쓰고, 아니면 새로 만든다. 서비스 요청과 응답 헤더에 싣고, 끝나면 접근 로그 한 줄을 남긴다 |
| 2 | [auth/AuthenticationWebFilter.java](../../../gateway/src/main/java/com/opstalk/gateway/auth/AuthenticationWebFilter.java) | 인증 네 단계 (아래 흐름) |
| 3 | `application.yml` routes | 경로별로 서비스에 전달한다. `StripPrefix=1` 로 `/api` 를 뗀다 |
| — | [auth/AuthController.java](../../../gateway/src/main/java/com/opstalk/gateway/auth/AuthController.java) | `/api/auth/login`·`logout`·`me` 는 Gateway 가 직접 처리한다 |
| — | `web/GatewayErrorHandler.java` | 모든 오류를 서비스와 같은 형식(`code`, `message`, `traceId`)으로 바꾼다. 연결 거부·이름 못 찾음은 503 |
| — | `route/DnsCacheConfig.java` | 서비스 주소를 5초만 기억한다 (5장) |

```
① 밖에서 온 X-Operator-Id 는 무조건 지운다 (위조 방지)
② 공개 경로면 통과한다
③ ACCESS_TOKEN 쿠키의 JWT 검증 ─▶ 실패면 401
④ JWT 의 운영자 ID 를 X-Operator-Id 로 넣고, Cookie 헤더는 서비스로 넘기지 않는다
```

> 공개 경로(로그인 없이 되는 곳)는 4개이다: `/api/auth/login`, `/api/auth/logout`, `/api/health`, `/actuator/**`.

## 3. 경로

경로 6줄이다. 위 표에 없는 경로는 404 이다.

| 경로 | 서비스 | 비고 |
|---|---|---|
| `/api/orders/**`, `/api/customers/**` | 주문 :8081 | |
| `/api/stocks/**`, `/api/products/**` | 재고 :8082 | |
| `/api/notifications/**` | 알림 :8083 | 응답 시간 제한 없음 (SSE) |
| `/api/agent/**` | 에이전트 :8084 | 응답 시간 제한 없음 (채팅 스트리밍) |
| `/api/simulator/**` | 시뮬레이터 :8086 | 화면의 `/simulator` 가 쓴다 |
| `/api/health` | Gateway 자신 | 시연 확인용 (`/actuator/health`) |

## 4. 로그인

항목 5개이다.

| 항목 | 값 |
|---|---|
| 계정 | `auth.operators` (설정 파일). 비밀번호는 `{bcrypt}` 해시만 둔다. 기본 계정 operator1(김운영), operator2(이물류) |
| 토큰 | HS256 JWT, `sub` = 운영자 ID, `name`. 유효 8시간 (`auth.jwt.ttl`) |
| 쿠키 | `ACCESS_TOKEN`, HttpOnly, SameSite=Lax, Path=/. Secure 는 `AUTH_COOKIE_SECURE`(로컬 false) |
| 실패 | 아이디·비밀번호 중 어느 쪽이 틀렸는지 알려 주지 않는다 → 401 `LOGIN_FAILED` |
| 토큰 오류 | 위조·만료·형식 오류를 구분하지 않고 401 `UNAUTHENTICATED` |

**화면은 같은 출처(`/api`)로만 부른다.** 그래서 쿠키가 자동으로 실리고 CORS 설정이 없다.

> 근거는 [ADR-0016](../../adr/0016-gateway-auth-jwt-cookie.md), [06 2장](../../06-api-spec.md)이다.

## 5. 서비스가 다시 켜졌을 때 (DNS 캐시 5초)

**Reactor Netty 의 DNS 캐시를 `services.dns-cache-ttl: 5s` 로 제한한다.** 컨테이너를 껐다 켜면 IP 가 바뀔 수 있다. Docker 내장 DNS 는 주소를 600초 동안 기억하라고 알려 주는데, 그대로 따르면 서비스가 살아나도 Gateway 가 최대 10분 동안 옛 IP 로 연결해 503 이 계속된다.

```java
@Bean
HttpClientCustomizer dnsCacheTtl(@Value("${services.dns-cache-ttl}") Duration ttl) {
    return httpClient -> httpClient.resolver(spec -> spec.cacheMaxTimeToLive(ttl));
}
```

| 대가 | 영향 |
|---|---|
| 5초마다 주소를 다시 묻는다 | 로컬 DNS 라 비용이 거의 없다 |

이미 Kafka 로 넘어간 Saga 처리는 Gateway 와 관계없이 계속된다.

> 근거는 [ADR-0025](../../adr/0025-gateway-dns-cache-5s.md), [11 1장](../../11-infra-local.md)이다.

## 6. 지켜야 할 규칙

규칙 4개이다.

| 규칙 | 이유 |
|---|---|
| 서비스는 `X-Operator-Id` 를 Gateway 가 넣은 값으로만 믿는다 | Gateway 가 밖에서 온 같은 헤더를 지우므로 위조할 수 없다. 서비스 포트를 밖에 열지 않는 것이 전제이다 |
| 토큰 쿠키를 서비스로 넘기지 않는다 | 서비스가 토큰을 볼 이유가 없다 |
| 모든 오류는 공통 형식 | 화면이 `ApiError` 하나로 처리한다 ([06 1.3](../../06-api-spec.md)) |
| JWT 비밀 키는 32바이트 이상, 환경 변수 `JWT_SECRET` | 기본값은 로컬 전용이다 |

## 7. 테스트

테스트 클래스 1개, 확인 항목 6개이다. 경로는 `gateway/src/test/java/com/opstalk/gateway/GatewayAuthIntegrationTest`, 실행은 `./gradlew :gateway:test` 이다.

| 확인하는 것 |
|---|
| 로그인하면 HttpOnly 쿠키, 틀리면 401 `LOGIN_FAILED`(없는 아이디도 같은 응답), 빈 값은 400 |
| 쿠키가 없으면 401 이고 서비스로 넘기지 않는다 |
| **밖에서 넣은 `X-Operator-Id` 는 무시하고 JWT 의 운영자를 넘긴다** |
| 서명이 다르거나 만료된 토큰은 401 |
| traceId 를 만들거나 이어 쓰고, 이상한 값은 바꾼다 |
| 서비스가 꺼져 있으면 503 과 공통 에러 형식, 없는 경로는 404 |

## 8. 고칠 때 어디를 보나

하고 싶은 일 3가지이다.

| 하고 싶은 일 | 손댈 곳 |
|---|---|
| 새 서비스 경로 | `application.yml` routes (+ `services.*-url`, compose 환경 변수) |
| 로그인 없이 열 경로 | `AuthenticationWebFilter.PUBLIC_PATHS` |
| 운영자 계정 | `auth.operators` (비밀번호는 bcrypt 해시, 환경 변수로 덮어쓰기) |

## 더 보기

[06 1·2장](../../06-api-spec.md) · [11 로컬 인프라](../../11-infra-local.md) · [프론트](frontend.md) · [전체 안내서](../README.md)
