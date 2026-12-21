// OpsTalk API 를 gateway 로 부르는 공통 함수 (docs/performance.md)
import http from 'k6/http';
import { check, fail } from 'k6';
import { randomBytes } from 'k6/crypto';

export const BASE = __ENV.BASE_URL || 'http://gateway:8080/api';
export const PROMETHEUS = __ENV.PROMETHEUS_URL || 'http://prometheus:9090';

// 시드 품목 (infra 시드, reset-demo.sh 이후 B-200 5개·C-300 300개)
export const PRODUCTS = {
  'B-200': '라벨 프린터',
  'C-300': '감열 라벨 롤 (1000매)',
};
const CUSTOMER_IDS = [1, 2, 3, 4]; // 시드 거래처 4곳

/** UUID v4 (외부 라이브러리 없이 k6/crypto 로) */
export function uuidv4() {
  const b = new Uint8Array(randomBytes(16));
  b[6] = (b[6] & 0x0f) | 0x40;
  b[8] = (b[8] & 0x3f) | 0x80;
  const h = Array.from(b, (x) => x.toString(16).padStart(2, '0')).join('');
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
}

/** setup() 에서 한 번 로그인하고 쿠키 값을 모든 VU 에 넘긴다 (토큰 8시간) */
export function login() {
  const res = http.post(
    `${BASE}/auth/login`,
    JSON.stringify({ username: __ENV.OPSTALK_USER || 'operator1', password: __ENV.OPSTALK_PASSWORD }),
    { headers: { 'Content-Type': 'application/json' } },
  );
  if (res.status !== 200) fail(`로그인 실패 status=${res.status}`);
  const token = res.cookies.ACCESS_TOKEN && res.cookies.ACCESS_TOKEN[0].value;
  if (!token) fail('ACCESS_TOKEN 쿠키 없음');
  return token;
}

function headers(token, write) {
  const h = { Cookie: `ACCESS_TOKEN=${token}`, 'Content-Type': 'application/json' };
  if (write) h['Idempotency-Key'] = `load-${uuidv4()}`; // 쓰기 API 는 모두 키가 필요 (ADR-0014)
  return { headers: h };
}

function params(token, write, name) {
  return Object.assign(headers(token, write), { tags: { name } });
}

/** 주문 등록 → 202 + orderId */
export function createOrder(token, sku, quantity = 1) {
  const body = {
    customerId: CUSTOMER_IDS[Math.floor(Math.random() * CUSTOMER_IDS.length)],
    sku,
    productName: PRODUCTS[sku],
    quantity,
    channel: 'MANUAL',
  };
  const res = http.post(`${BASE}/orders`, JSON.stringify(body), params(token, true, 'POST /orders'));
  check(res, { '주문 등록 202': (r) => r.status === 202 });
  return res.status === 202 ? res.json('orderId') : null;
}

// 출고·취소: 주문이 아직 PENDING 이거나 다른 요청이 먼저 바꿨으면 409 (정상 거절, 오류로 세지 않음)
const STATE_CONFLICT_OK = http.expectedStatuses(200, 409);

export function shipOrder(token, orderId) {
  return http.post(
    `${BASE}/orders/${orderId}/ship`,
    null,
    Object.assign(params(token, true, 'POST /orders/{id}/ship'), { responseCallback: STATE_CONFLICT_OK }),
  );
}

export function cancelOrder(token, orderId) {
  return http.post(
    `${BASE}/orders/${orderId}/cancel`,
    JSON.stringify({ memo: '부하 테스트' }),
    Object.assign(params(token, true, 'POST /orders/{id}/cancel'), { responseCallback: STATE_CONFLICT_OK }),
  );
}

export function listOrders(token) {
  return http.get(`${BASE}/orders?size=20`, params(token, false, 'GET /orders'));
}

export function getStock(token, sku) {
  const res = http.get(`${BASE}/stocks/${sku}`, params(token, false, 'GET /stocks/{sku}'));
  return res.status === 200 ? res.json() : null;
}

export function receive(token, sku, quantity) {
  const res = http.post(
    `${BASE}/stocks/${sku}/receipts`,
    JSON.stringify({ quantity, memo: '부하 테스트 준비' }),
    params(token, true, 'POST /stocks/{sku}/receipts'),
  );
  if (res.status !== 201) fail(`입고 실패 sku=${sku} status=${res.status} body=${res.body}`);
}

/** 상태별 주문 수 (목록 API 의 totalElements) */
export function countOrders(token, sku, status) {
  const res = http.get(`${BASE}/orders?sku=${sku}&status=${status}&size=1`, params(token, false, 'GET /orders (count)'));
  return res.status === 200 ? res.json('totalElements') : -1;
}

/** Prometheus 즉시 쿼리 → 첫 값 (없으면 0) */
export function promValue(query) {
  const res = http.get(`${PROMETHEUS}/api/v1/query?query=${encodeURIComponent(query)}`, {
    tags: { name: 'prometheus' },
    responseCallback: http.expectedStatuses(200),
  });
  if (res.status !== 200) return NaN;
  const result = res.json('data.result');
  return result && result.length ? Number(result[0].value[1]) : 0;
}
