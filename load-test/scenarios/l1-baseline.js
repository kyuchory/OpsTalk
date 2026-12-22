// L1 기준선: 초당 5건 주문 등록을 1분 (부하가 없을 때의 응답 시간·Saga 시간)
import { login, createOrder, getStock, receive } from '../lib/api.js';
import { summaryWriter, perName } from '../lib/summary.js';

const SKU = 'C-300';

export const options = {
  scenarios: {
    baseline: { executor: 'constant-arrival-rate', rate: 5, timeUnit: '1s', duration: '1m', preAllocatedVUs: 5, maxVUs: 20 },
  },
  thresholds: perName(['POST /orders'], { 'http_req_failed{name:POST /orders}': ['rate<0.01'] }),
};

export function setup() {
  const token = login();
  const stock = getStock(token, SKU);
  if (stock.available < 1000) receive(token, SKU, 1000);
  return { token, startedAt: Date.now() };
}

export default function (data) {
  createOrder(data.token, SKU);
}

export const handleSummary = summaryWriter('l1-baseline');
