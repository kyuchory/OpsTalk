#!/usr/bin/env bash
# k6 부하 시나리오 실행 (docs/performance.md). 앱과 monitoring profile 이 떠 있어야 한다.
#
#   ./load-test/run.sh l1            # L1 기준선 (1분)
#   ./load-test/run.sh l2            # L2 단계 증가 (최대 약 26분, 중단 기준에서 멈춤)
#   ./load-test/run.sh l3            # L3 같은 품목 동시 200건 (reset-demo.sh 직후)
#   RATE=35 ./load-test/run.sh l4    # L4 혼합 운영 10분
#
# 결과: load-test/results/<시나리오>-<시각>.json, Grafana 「OpsTalk 부하 테스트」
# 비밀번호는 로컬·시연 기본값(docs/11 6장). 바꿨으면 OPSTALK_PASSWORD 로 넘긴다.
set -euo pipefail
cd "$(dirname "$0")"

case "${1:-}" in
  l1) script=l1-baseline.js ;;
  l2) script=l2-ramp.js ;;
  l3) script=l3-same-sku.js ;;
  l4) script=l4-mixed.js ;;
  *) echo "사용법: $0 l1|l2|l3|l4"; exit 1 ;;
esac

docker run --rm -i \
  --network opstalk_default \
  -v "$PWD:/scripts" \
  -e OPSTALK_PASSWORD="${OPSTALK_PASSWORD:-opstalk1234}" \
  -e STEPS -e HOLD_S -e RATE -e DURATION_S \
  -e K6_PROMETHEUS_RW_SERVER_URL=http://prometheus:9090/api/v1/write \
  -e K6_PROMETHEUS_RW_TREND_STATS="p(95),avg,max" \
  grafana/k6:1.3.0 run --quiet -o experimental-prometheus-rw --tag testid="$1-$(date +%H%M%S)" "/scripts/scenarios/$script"
