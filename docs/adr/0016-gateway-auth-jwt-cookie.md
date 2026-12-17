# ADR-0016. 인증은 Gateway 의 설정 계정 + JWT HttpOnly 쿠키

| 상태 | 날짜 | 분류 | 출처 |
|---|---|---|---|
| 채택 | 2026-12-03 | 구조 | 00 D21, 06 2장, 11 6장 |

## 맥락

사용자는 운영 담당자 한 역할뿐이고 회원 관리는 범위 밖입니다. 그런데 알림·채팅 SSE 도 인증해야 합니다.

## 결정

- Gateway 가 설정 파일의 운영자 계정(BCrypt 해시)으로 로그인을 처리하고 JWT 를 **HttpOnly 쿠키**로 발급합니다(8시간).
- Gateway 가 JWT 를 검증하고, 외부에서 온 `X-Operator-Id` 를 지운 뒤 JWT 값으로 다시 넣어 하위 서비스에 전달합니다.

## 검토한 대안

- 회원 관리: 범위 밖 (00 3장)
- Authorization 헤더 토큰: 브라우저 SSE 는 헤더를 붙이기 어려워 쿠키를 택함 (00 D21 "SSE가 쿠키로 인증 가능")

## 결과와 대가

- 좋은 점: 하위 서비스는 인증을 몰라도 되고 `X-Operator-Id` 만 믿음
- 대가: 서비스 포트를 외부에 열면 헤더 위조가 가능 → Docker 에서 서비스 포트를 열지 않음(11 1장)

## 더 볼 곳

- [`AuthenticationWebFilter.java`](../../gateway/src/main/java/com/opstalk/gateway/auth/AuthenticationWebFilter.java)
- [`JwtTokens.java`](../../gateway/src/main/java/com/opstalk/gateway/auth/JwtTokens.java)
