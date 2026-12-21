// L4 혼합 운영: 등록 60% · 조회 20% · 출고 10% · 취소 10% 를 일정 속도로 10분 (RATE, 기본 초당 35건)
// 출고·취소는 VU 가 3초 이상 전에 등록한 자기 주문에 보낸다. 아직 PENDING 이면 409 (정상 거절)
import { login, createOrder, shipOrder, cancelOrder, listOrders, getStock, receive } from '../lib/api.js';
import { summaryWriter, perName } from '../lib/summary.js';

const SKU = 'C-300';
const RATE = Number(__ENV.RATE || 35);
const DURATION_S = Number(__ENV.DURATION_S || 600);
const NAMES = ['POST /orders', 'GET /orders', 'GET /stocks/{sku}', 'POST /orders/{id}/ship', 'POST /orders/{id}/cancel'];

export const options = {
  scenarios: {
    mixed: { executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s', duration: `${DURATION_S}s`, preAllocatedVUs: 50, maxVUs: 500 },
  },
  thresholds: perName(NAMES),
};

export function setup() {
  const token = login();
  const need = Math.ceil(RATE * DURATION_S * 0.6);
  const stock = getStock(token, SKU);
  if (stock.available < need) receive(token, SKU, need - stock.available + 1000);
  return { token, startedAt: Date.now(), rate: RATE, durationS: DURATION_S };
}

const mine = []; // 이 VU 가 등록한 주문 [orderId, 등록 시각]

function takeOld() {
  if (mine.length && Date.now() - mine[0][1] >= 3000) return mine.shift()[0];
  return null;
}

export default function (data) {
  const r = Math.random();
  if (r < 0.2) {
    if (r < 0.1) listOrders(data.token);
    else getStock(data.token, SKU);
    return;
  }
  if (r >= 0.8) {
    const id = takeOld();
    if (id !== null) {
      if (r < 0.9) shipOrder(data.token, id);
      else cancelOrder(data.token, id);
      return;
    }
  }
  const id = createOrder(data.token, SKU);
  if (id !== null) mine.push([id, Date.now()]);
}

export const handleSummary = summaryWriter('l4-mixed');
