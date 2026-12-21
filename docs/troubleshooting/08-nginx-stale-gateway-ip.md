# 08. gateway 를 다시 만들면 화면 API 가 502 이다

> 분야: 인프라 · 대상: 프론트 Nginx · 해결: [#39](https://github.com/kyuchory/OpsTalk/pull/39) (2026-12-15) · 설정: [`frontend/nginx.conf`](../../frontend/nginx.conf)

## 0. 한눈에 보기

| 질문 | 한 줄 답 |
|---|---|
| 무엇이 문제였나 | gateway 컨테이너를 다시 만들면 화면의 `/api` 호출이 모두 502 였다 |
| 왜 생겼나 | Nginx 가 시작할 때 찾은 gateway IP 를 계속 썼다 |
| 어떻게 고쳤나 | Docker DNS(`resolver 127.0.0.11 valid=10s`)로 10초마다 이름을 다시 찾는다 |
| 어떻게 확인했나 | gateway 를 다른 IP 로 다시 만든 뒤 `/api` 호출: 수정 전 502, 수정 후 정상 |

## 1. 증상

화면(Nginx)은 `/api/**` 를 gateway 로 넘긴다. gateway 를 다시 만들어 IP 가 바뀌면, gateway 는 정상인데 화면의 모든 API 가 502 였다.

## 2. 원인

Nginx 는 `proxy_pass` 에 적힌 이름을 시작할 때 한 번만 IP 로 바꾸고 그 값을 계속 쓴다. <!-- 확인 필요: 추론으로 추가 -->

## 3. 해결

`frontend/nginx.conf` 에 Docker 내장 DNS 를 resolver 로 두고 10초 동안만 기억하게 했다.

```
resolver 127.0.0.11 valid=10s;
```

프론트 이미지를 다시 빌드해야 적용된다(`--build`).

## 4. 확인

Nginx 설정만 따로 떼어 실험했다.

| 조건 | 결과 |
|---|---|
| gateway 를 다른 IP 로 다시 만든 뒤 `/api` 호출, 수정 전 | 502 |
| 같은 조건, 수정 후 | 정상 |

## 5. 같은 종류의 문제

gateway 에서 각 서비스로 가는 길에도 같은 문제가 있었다. [09](09-gateway-dns-cache.md)에서 고쳤다.

> 컨테이너 이름으로 프록시하는 곳은 이름을 다시 찾는 주기를 정해 둔다.
