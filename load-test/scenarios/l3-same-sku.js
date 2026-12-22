// L3 같은 품목 동시 주문: B-200 가용을 50 으로 맞추고 200건을 한꺼번에 → 확정 50, 보류 150, 예약 +50 (docs/13 S4 를 부하로)
import { check, fail, sleep } from 'k6';
import { login, createOrder, getStock, receive, countOrders } from '../lib/api.js';
import { summaryWriter, perName } from '../lib/summary.js';

const SKU = 'B-200';
const AVAILABLE = 50;
const ORDERS = 200;

export const options = {
  scenarios: {
    burst: { executor: 'per-vu-iterations', vus: ORDERS, iterations: 1, maxDuration: '30s' },
  },
  thresholds: perName(['POST /orders'], { checks: ['rate==1'] }),
};

export function setup() {
  const token = login();
  let stock = getStock(token, SKU);
  if (stock.available > AVAILABLE) fail(`${SKU} 가용 ${stock.available} > ${AVAILABLE}: reset-demo.sh 후 실행`);
  if (stock.available < AVAILABLE) receive(token, SKU, AVAILABLE - stock.available);
  stock = getStock(token, SKU);
  return {
    token,
    startedAt: Date.now(),
    before: {
      confirmed: countOrders(token, SKU, 'CONFIRMED'),
      stockShort: countOrders(token, SKU, 'STOCK_SHORT'),
      reserved: stock.reserved,
      available: stock.available,
    },
  };
}

export default function (data) {
  createOrder(data.token, SKU);
}

export function teardown(data) {
  const b = data.before;
  let confirmed = 0;
  let stockShort = 0;
  for (let i = 0; i < 60; i++) {
    confirmed = countOrders(data.token, SKU, 'CONFIRMED') - b.confirmed;
    stockShort = countOrders(data.token, SKU, 'STOCK_SHORT') - b.stockShort;
    if (confirmed + stockShort >= ORDERS) break;
    sleep(1);
  }
  const stock = getStock(data.token, SKU);
  console.log(`확정 +${confirmed}, 보류 +${stockShort}, 예약 ${b.reserved} → ${stock.reserved}, 가용 ${stock.available}`);
  check(null, {
    [`확정 ${AVAILABLE}건`]: () => confirmed === AVAILABLE,
    [`보류 ${ORDERS - AVAILABLE}건`]: () => stockShort === ORDERS - AVAILABLE,
    [`예약 +${AVAILABLE}`]: () => stock.reserved - b.reserved === AVAILABLE,
    '가용 0': () => stock.available === 0,
  });
}

export const handleSummary = summaryWriter('l3-same-sku');
