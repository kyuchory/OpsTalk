# 04. 정상적인 SSE 시간 초과가 503 오류로 찍힌다

> 분야: 로그·SSE · 모듈: common (알림·채팅 SSE 모두) · 해결: [#32](https://github.com/kyuchory/OpsTalk/pull/32) (2026-12-14) · 코드: [`GlobalExceptionHandler`](../../common/src/main/java/com/opstalk/common/web/GlobalExceptionHandler.java)

## 0. 한눈에 보기

| 질문 | 한 줄 답 |
|---|---|
| 무엇이 문제였나 | SSE 연결이 정한 시간에 끝날 때마다 `요청 처리 실패 status=503 AsyncRequestTimeoutException` 이 ERROR 와 스택 트레이스로 남았다 |
| 왜 생겼나 | 공통 예외 처리기의 마지막 `@ExceptionHandler(Exception.class)` 가 시간 초과를 장애로 보고 JSON 을 쓰려 했다 |
| 어떻게 고쳤나 | `AsyncRequestTimeoutException` 전용 처리기를 두고 DEBUG 로그만 남긴 뒤 본문 없이 끝낸다 |
| 어떻게 확인했나 | 0.3초 뒤 시간 초과되는 테스트용 SSE 로 수정 전 실패, 수정 후 통과 |

## 1. 증상

SSE 연결은 정한 시간이 지나면 끝난다. 알림은 30분, 채팅은 2분이다. 화면은 다시 연결하므로 정상 동작이다.

그런데 서버 로그에는 끝날 때마다 ERROR 가 남았다. PR #30 의 CI 로그에도 찍혀 있었다. 장애 시연 때 로그를 보여 주면 진짜 장애와 헷갈린다.

## 2. 원인

정한 시간이 지나면 Spring 이 `AsyncRequestTimeoutException` 을 던진다. 이 예외를 받는 전용 처리기가 없었다.

```
[시간 초과] Spring ─▶ AsyncRequestTimeoutException ─▶ @ExceptionHandler(Exception.class)
                                                     ├─▶ 503 장애로 판단, ERROR + 스택
                                                     └─▶ 이미 text/event-stream 인 응답에 JSON 을 쓰려 함
```

## 3. 해결

`GlobalExceptionHandler` 에 `@ExceptionHandler(AsyncRequestTimeoutException.class)` 를 추가했다.

| 하는 일 | 이유 |
|---|---|
| DEBUG 로그만 남긴다 | 정상 종료이다 |
| `null` 을 돌려준다 | 반환형이 `ResponseEntity` 일 때 `null` 은 "응답 처리 완료"이다. SSE 는 응답이 이미 시작돼 본문을 쓸 수 없다 |

다른 예외 처리는 그대로이다. 알림 SSE 와 채팅 SSE 에 모두 적용되고, 각 서비스 코드는 고치지 않았다.

## 4. 확인

테스트 앱에 "이벤트 하나를 보내고 0.3초 뒤 시간 초과되는 SSE" 를 만들고 `CommonWebTest` 에 검사를 추가했다.

| | 결과 |
|---|---|
| 수정 전 | 새 테스트 실패 (로그에 `요청 처리 실패`·`AsyncRequestTimeoutException`) |
| 수정 후 | SSE 응답 200, 이벤트 그대로, 오류 로그 없음 |

> 정상 동작이 ERROR 로 찍히면 진짜 장애를 가린다. 예상된 예외는 전용 처리기로 조용히 끝낸다.
