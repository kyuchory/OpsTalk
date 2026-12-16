#!/usr/bin/env bash
# 시연 시작 상태로 되돌립니다 (docs/demo-runbook.md). 로컬 compose 전용.
#
#   ./scripts/reset-demo.sh          # 지우기 전에 확인을 물음
#   ./scripts/reset-demo.sh --yes    # 묻지 않음
#
# 지움: 주문·재고·입고·알림·대화·확인 카드·readModel, Kafka 이벤트, 시드에 없는 품목(E2E 의 T-...)
# 남김: 거래처, 품목 4개, 정책 문서와 임베딩 (그래서 LLM 요청이 나가지 않음)
#
# 끝나면: A-100 실재고 0·가용 0, 보류 2건 (△△유통 20개가 먼저 접수, OO상사(우선) 30개가 나중), B-200 5개, C-300 300개
set -euo pipefail
cd "$(dirname "$0")/.."

API=http://localhost:8080/api
# gateway 도 같이 껐다 켬: 여러 서비스를 다시 켜면 컨테이너 IP 가 서로 바뀌는데, gateway 는 예전 IP 를 한동안 기억해 503 이 남
SERVICES="gateway order-service stock-service notification-service readmodel-projector agent-service simulator"

dc() { docker compose -f infra/docker-compose.yml --profile app "$@"; }
sql() { dc exec -T postgres psql -U postgres -d opstalk -v ON_ERROR_STOP=1 -qtA "$@"; }
topics() { dc exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 "$@"; }
step() { printf '\n▶ %s\n' "$1"; }
fail() { printf '\n✗ %s\n' "$1" >&2; exit 1; }

# wait_for <설명> <기대값> <SQL>: 최대 60초
wait_for() {
  local actual=""
  for _ in $(seq 60); do
    actual=$(sql -c "$3")
    [ "$actual" = "$2" ] && return 0
    sleep 1
  done
  fail "$1: 기대 '$2', 실제 '$actual'"
}

if [ "${1:-}" != "--yes" ]; then
  echo "로컬 opstalk 의 주문·재고·알림·대화와 Kafka 이벤트를 모두 지웁니다. 되돌릴 수 없습니다."
  read -r -p "계속할까요? [y/N] " answer
  [ "$answer" = "y" ] || { echo "취소했습니다."; exit 0; }
fi

step "서비스 멈춤"
dc up -d --wait postgres kafka
# shellcheck disable=SC2086
dc stop $SERVICES

step "Kafka 토픽 다시 만들기"
# DB 의 processed_events 를 지우므로, 옛 이벤트가 남아 있으면 다시 반영될 수 있어 같이 비움
for t in order-events stock-events; do
  topics --delete --if-exists --topic "$t"
done
for _ in $(seq 30); do
  topics --list | grep -qE '^(order|stock)-events$' || break
  sleep 1
done
dc run --rm --no-deps kafka-init >/dev/null

step "DB 비우기"
sql <<'SQL'
BEGIN;
TRUNCATE order_svc.orders, order_svc.outbox, order_svc.processed_events, order_svc.idempotency_record,
         stock_svc.stock_receipt, stock_svc.stock_reservation, stock_svc.outbox,
         stock_svc.processed_events, stock_svc.idempotency_record,
         notification_svc.notification, notification_svc.processed_events,
         readmodel.order_status, readmodel.stock_snapshot, readmodel.processed_events,
         agent_svc.message, agent_svc.pending_action_item, agent_svc.pending_action,
         agent_svc.conversation, agent_svc.idempotency_record
         RESTART IDENTITY;
DELETE FROM stock_svc.stock   WHERE sku NOT IN ('A-100', 'B-200', 'C-300', 'D-400');
DELETE FROM stock_svc.product WHERE sku NOT IN ('A-100', 'B-200', 'C-300', 'D-400');
UPDATE stock_svc.stock SET on_hand = 0, reserved = 0;
-- 주문 번호를 1001 부터 (채팅에서 수량과 헷갈리지 않게)
ALTER SEQUENCE order_svc.orders_order_id_seq RESTART WITH 1001;
COMMIT;
SQL

step "서비스 켜기 (1~2분)"
dc up -d --wait --wait-timeout 300
# 재고 서비스가 기동하면서 초기 재고를 입고함 (A-100 20, B-200 5, C-300 300)
wait_for "초기 재고" "20" "SELECT on_hand FROM stock_svc.stock WHERE sku = 'A-100'"

# 화면(Nginx)에서 gateway 까지 이어지는지
for i in $(seq 30); do
  curl -fs -o /dev/null http://localhost:3000/api/health && break
  [ "$i" -lt 30 ] || fail "http://localhost:3000 에서 gateway 에 연결할 수 없음"
  sleep 1
done

step "시연용 주문 만들기"
COOKIE=$(mktemp)
trap 'rm -f "$COOKIE"' EXIT
curl -fsS -o /dev/null -c "$COOKIE" -H 'Content-Type: application/json' \
  -d '{"username":"operator1","password":"opstalk1234"}' "$API/auth/login" \
  || fail "로그인 실패 (운영자 비밀번호를 바꿨다면 이 스크립트도 맞춰야 함)"

post() { # post <경로> <본문>
  curl -fsS -o /dev/null -b "$COOKIE" -H 'Content-Type: application/json' \
    -H "Idempotency-Key: reset-demo-$(date +%s)-$RANDOM" -d "$2" "$API$1" || fail "요청 실패: $1"
}
# order <거래처 이름> <수량> <기대 상태>: 등록하고 결과가 정해질 때까지 기다림 (접수 순서 보장)
order() {
  local customer
  customer=$(sql -c "SELECT customer_id FROM order_svc.customer WHERE name = '$1'")
  post /orders "{\"customerId\":$customer,\"sku\":\"A-100\",\"productName\":\"무선 바코드 스캐너\",\"quantity\":$2,\"channel\":\"MANUAL\"}"
  wait_for "$1 주문" "$3" "SELECT status FROM order_svc.orders ORDER BY order_id DESC LIMIT 1"
}
order '□□마트' 20 CONFIRMED    # 1001: 초기 재고 20개를 모두 내보내 가용 0 으로
post /orders/1001/ship '{}'
wait_for "A-100 출고" "0|0" "SELECT on_hand, reserved FROM stock_svc.stock WHERE sku = 'A-100'"
order '△△유통' 20 STOCK_SHORT  # 1002: 먼저 접수, 일반 거래처
order 'OO상사' 30 STOCK_SHORT   # 1003: 나중 접수, 우선 거래처 → 재처리 때 먼저 나와야 함

step "시작 상태 확인"
wait_for "현황 A-100 가용" "0" "SELECT available FROM readmodel.stock_snapshot WHERE sku = 'A-100'"
wait_for "현황 주문" "1001:SHIPPED,1002:STOCK_SHORT,1003:STOCK_SHORT" \
  "SELECT string_agg(order_id || ':' || status, ',' ORDER BY order_id) FROM readmodel.order_status"
wait_for "미발행 이벤트" "0" \
  "SELECT (SELECT count(*) FROM order_svc.outbox WHERE published_at IS NULL) + (SELECT count(*) FROM stock_svc.outbox WHERE published_at IS NULL)"
policies=$(sql -c "SELECT count(*) FROM agent_svc.policy_document")
[ "$policies" -gt 0 ] || echo "⚠ 정책 문서가 없습니다. infra/.env 의 OPENAI_API_KEY 를 확인하고 agent-service 를 다시 켜세요."

printf '\n✓ 준비 완료: A-100 가용 0, 보류 2건 (1002 △△유통 20개, 1003 OO상사 30개), 정책 문서 %s개\n' "$policies"
echo "  이미 열어 둔 화면은 새로고침하세요: http://localhost:3000"
