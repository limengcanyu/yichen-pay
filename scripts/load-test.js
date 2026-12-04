import http from 'k6/http';
import { check } from 'k6';

// 压测主链路：创建支付 → 渠道回调成功 → 查询 → 全额退款
// 用法见 README「压测」一节；BASE_URL 在容器内用 host.docker.internal 指回宿主机。
const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const API_KEY = __ENV.YICHEN_API_KEY || '';

export const options = {
  vus: Number(__ENV.VUS || 10),
  duration: __ENV.DURATION || '30s',
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<800'],
  },
};

const AUTH_HEADERS = API_KEY ? { 'X-API-Key': API_KEY } : {};
const JSON_HEADERS = { 'Content-Type': 'application/json', ...AUTH_HEADERS };

export default function () {
  const run = `${__VU}-${__ITER}-${Date.now()}`;

  const create = http.post(
    `${BASE}/api/payments`,
    JSON.stringify({
      merchantOrderNo: `LOAD-${run}`,
      amountMinor: 9900,
      currency: 'CNY',
      subject: '压测订单',
      idempotencyKey: `load-${run}`,
    }),
    { headers: JSON_HEADERS, tags: { name: 'create-payment' } },
  );
  const created = check(create, {
    '创建支付返回 201': (r) => r.status === 201,
  });
  if (!created) return;

  const id = JSON.parse(create.body).id;

  const pay = http.post(`${BASE}/api/dev/payments/${id}/pay`, null, {
    headers: AUTH_HEADERS,
    tags: { name: 'pay-payment' },
  });
  check(pay, { '渠道回调返回 200': (r) => r.status === 200 });

  const query = http.get(`${BASE}/api/payments/${id}`, {
    headers: AUTH_HEADERS,
    tags: { name: 'query-payment' },
  });
  check(query, { '查询支付返回 200': (r) => r.status === 200 });

  const refund = http.post(
    `${BASE}/api/payments/${id}/refunds`,
    JSON.stringify({
      amountMinor: 9900,
      currency: 'CNY',
      idempotencyKey: `refund-${run}`,
      reason: '压测退款',
    }),
    { headers: JSON_HEADERS, tags: { name: 'refund-payment' } },
  );
  check(refund, { '退款返回 201': (r) => r.status === 201 });
}
