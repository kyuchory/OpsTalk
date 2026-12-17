# 시뮬레이터 (simulator)

> 시연용 **외부 채널 주문 생성기**입니다. "쇼핑몰에서 주문이 몰려 들어오는" 상황을 만들려고, 무작위 주문 N건을 간격을 두고 주문 서비스에 직접 넣습니다.
>
> 포트 8086 · DB 없음 · 담당 신규철 · 기준 2026-12-17 develop (코드를 읽고 정리함)

## 1. 한눈에

```
화면 /simulator ──POST /api/simulator/bursts──▶ Gateway ──▶ 시뮬레이터
                                                              │ 주문 N건 (channel=EXTERNAL)
                                                              ▼
                                                주문 서비스 :8081  (Gateway 를 거치지 않음)
```

- 화면 → 시뮬레이터는 **Gateway 를 거칩니다**(로그인 필요).
- 시뮬레이터 → 주문 서비스는 **직접** 부릅니다. 외부 시스템이 주문을 넣는 것과 같게 하려는 것입니다. 그래서 운영자 헤더가 없고, 주문의 등록자는 null, `channel=EXTERNAL` 입니다.

## 2. 코드 지도

> 모든 패키지와 파일의 설명: [패키지 안내서 · simulator](../packages/simulator.md)

경로 기준: `simulator/src/main/java/com/opstalk/simulator/`

| 파일 | 요점 |
|---|---|
| `api/BurstController.java` | `POST /simulator/bursts`(202 + burstId), `GET /simulator/bursts/{burstId}`(진행) |
| `api/BurstRequest.java` | `count` 1–500, `skus` 1–20개, `intervalMs` 0–10000 |
| [burst/BurstService.java](../../../simulator/src/main/java/com/opstalk/simulator/burst/BurstService.java) | 시작할 때 거래처·품목 이름을 한 번 조회 → 주문 N건을 `intervalMs` 간격으로 예약 실행 |
| `client/OrderClient.java`, `StockClient.java` | 주문 서비스(`/customers`, `/orders`), 재고 서비스(`/stocks?skus=`) 호출 |

## 3. 주문 한 건

| 항목 | 값 |
|---|---|
| 거래처 | 주문 서비스의 거래처 중 무작위 |
| 품목 | 요청한 `skus` 중 무작위. 재고에 없는 코드도 됨 → 주문 서비스가 받아 재고 서비스가 `UNKNOWN_SKU` 로 보류 |
| 수량 | 1–20 무작위 |
| 멱등 키 | 건마다 새 UUID |
| traceId | 시작 요청의 traceId 를 모든 주문에 이어 씀 (로그로 한 번의 시뮬레이션을 따라갈 수 있음) |

- 시작할 때 거래처·품목을 못 가져오면 **502** 이고 주문을 하나도 보내지 않습니다.
- 주문 하나가 실패하면 실패 수만 세고 나머지는 계속 보냅니다.
- 진행 상황(`requested`, `sent`, `failed`. `sent + failed = requested` 이면 끝)은 **메모리에만** 둡니다. 최근 100건까지, 재시작하면 사라집니다.

시연에서는 알림 서비스를 끈 채 C-300 주문 5건을 300ms 간격으로 넣어, "외부 주문은 계속 처리되고 다시 켜면 밀린 알림이 도착한다"를 보여 줍니다 ([demo-runbook 3장](../../demo-runbook.md)).

## 4. 설정 · 테스트

| 키 | 기본값 | 뜻 |
|---|---|---|
| `services.order-url` · `stock-url` | `http://localhost:8081` · `8082` | compose 에서는 컨테이너 이름 |
| `services.connect-timeout` · `read-timeout` | 2초 · 5초 | 서비스 호출 한도 |

`simulator/src/test/java/com/opstalk/simulator/BurstIntegrationTest` · 실행 `./gradlew :simulator:test`

- 요청한 수만큼 무작위 외부 채널 주문을 보내고 진행을 알려 줌
- 주문 서비스가 거절한 주문은 실패로 셈
- 거래처를 못 가져오면 502 이고 주문을 보내지 않음
- 범위를 벗어난 요청은 400, 없는 burstId 는 404

## 더 보기

[06 7장 시뮬레이터 API](../../06-api-spec.md) · [주문](order.md) · [Gateway](gateway.md) · [전체 안내서](../README.md)
