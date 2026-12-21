// 시나리오 결과를 results/<이름>-<시각>.json 으로 남기고 화면에 요약을 찍는다
import { textSummary } from './text-summary.js';

export function summaryWriter(name) {
  return function handleSummary(data) {
    const stamp = new Date().toISOString().replace(/[:.]/g, '-');
    const out = {
      scenario: name,
      setup: data.setup_data || null,
      finishedAt: new Date().toISOString(),
      metrics: data.metrics,
    };
    return {
      stdout: textSummary(data),
      [`/scripts/results/${name}-${stamp}.json`]: JSON.stringify(out, null, 2),
    };
  };
}

/**
 * 요청 이름별 지표가 요약에 나오도록 임계값을 건다 (k6 는 임계값이 있는 하위 지표만 계산).
 * 실제 판정 기준은 extra 로 넘긴다.
 */
export function perName(names, extra = {}) {
  const t = {};
  for (const n of names) {
    t[`http_req_duration{name:${n}}`] = ['p(95)>=0'];
    t[`http_req_failed{name:${n}}`] = ['rate>=0'];
    t[`http_reqs{name:${n}}`] = ['count>=0'];
  }
  return Object.assign(t, extra);
}
