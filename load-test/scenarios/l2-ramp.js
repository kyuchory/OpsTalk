// L2 단계 증가: 초당 10 → 20 → … 건 주문 등록, 단계마다 10초 올리고 2분 유지 (docs/performance.md 2장)
// 중단 기준(감시 시나리오가 10초마다 Prometheus 로 확인): 미발행 outbox 대기 10초, 주문 경로 p95 1초, 5xx 1%, Saga p95 10초
import exec from 'k6/execution';
import { sleep } from 'k6';
import { login, createOrder, getStock, receive, promValue } from '../lib/api.js';
import { summaryWriter, perName } from '../lib/summary.js';

const SKU = 'C-300';
const STEPS = (__ENV.STEPS || '10,20,30,40,50,60,80,100,150,200,250,300').split(',').map(Number);
const RAMP_S = 10;
const HOLD_S = Number(__ENV.HOLD_S || 120);
const TOTAL_S = STEPS.length * (RAMP_S + HOLD_S);

const stages = [];
for (const rate of STEPS) {
  stages.push({ target: rate, duration: `${RAMP_S}s` });
  stages.push({ target: rate, duration: `${HOLD_S}s` });
}

export const options = {
  scenarios: {
    ramp: {
      executor: 'ramping-arrival-rate',
      startRate: STEPS[0],
      timeUnit: '1s',
      stages,
      preAllocatedVUs: 50,
      maxVUs: 1000,
    },
    watch: { executor: 'constant-vus', vus: 1, duration: `${TOTAL_S}s`, exec: 'watch' },
  },
  thresholds: perName(['POST /orders']),
};

export function setup() {
  const token = login();
  const need = STEPS.reduce((sum, r) => sum + r * (RAMP_S + HOLD_S), 0);
  const stock = getStock(token, SKU);
  if (stock.available < need) receive(token, SKU, need - stock.available + 1000);
  return { token, startedAt: Date.now(), steps: STEPS, rampS: RAMP_S, holdS: HOLD_S, sku: SKU };
}

export default function (data) {
  createOrder(data.token, SKU);
}

const RULES = [
  ['미발행 outbox 대기 10초 초과', 'max(opstalk_outbox_oldest_age_seconds)', 10],
  [
    '주문 등록 p95 1초 초과',
    'histogram_quantile(0.95, sum by (le) (rate(spring_cloud_gateway_requests_seconds_bucket{routeId="order",httpMethod="POST"}[1m])))',
    1,
  ],
  [
    // 릴레이 개선 뒤 outbox 는 비어 있는데 소비가 밀려 Saga 만 길어지는 경우 (docs/performance.md 5.3)
    'Saga p95 10초 초과',
    'histogram_quantile(0.95, sum by (le) (rate(opstalk_order_saga_seconds_bucket[1m])))',
    10,
  ],
  [
    '주문 등록 5xx 1% 초과',
    'sum(rate(spring_cloud_gateway_requests_seconds_count{routeId="order",httpMethod="POST",httpStatusCode=~"5.."}[1m])) / sum(rate(spring_cloud_gateway_requests_seconds_count{routeId="order",httpMethod="POST"}[1m]))',
    0.01,
  ],
];

/** 10초마다 중단 기준 확인. 넘으면 그때 단계와 이유를 남기고 테스트를 멈춘다 */
export function watch(data) {
  sleep(10);
  const elapsed = (Date.now() - data.startedAt) / 1000;
  const step = Math.min(STEPS.length - 1, Math.floor(elapsed / (RAMP_S + HOLD_S)));
  for (const [reason, query, limit] of RULES) {
    const v = promValue(query);
    if (v > limit) {
      console.warn(`중단: ${reason} (값 ${v.toFixed(3)}) 단계 ${step + 1} = 초당 ${STEPS[step]}건, 시작 후 ${elapsed.toFixed(0)}초`);
      exec.test.abort(`${reason} @ 초당 ${STEPS[step]}건`);
    }
  }
}

export const handleSummary = summaryWriter('l2-ramp');
