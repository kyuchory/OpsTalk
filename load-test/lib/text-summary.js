// 화면용 짧은 요약 (외부 라이브러리 없이): 요청 이름별 수·p95·실패율과 check 통과율
export function textSummary(data) {
  const m = data.metrics;
  const lines = ['', '== 요약 =='];
  for (const [key, v] of Object.entries(m)) {
    const match = key.match(/^http_req_duration\{name:(.+)\}$/);
    if (!match || !v.values) continue;
    const failed = m[`http_req_failed{name:${match[1]}}`];
    const reqs = m[`http_reqs{name:${match[1]}}`];
    lines.push(
      `${match[1].padEnd(28)} 요청 ${String(reqs ? reqs.values.count : '-').padStart(7)}` +
        `  p95 ${v.values['p(95)'].toFixed(1).padStart(8)} ms` +
        `  실패율 ${failed ? (failed.values.rate * 100).toFixed(2) : '-'}%`,
    );
  }
  if (m.checks) lines.push(`check 통과율 ${(m.checks.values.rate * 100).toFixed(2)}%`);
  if (m.dropped_iterations) lines.push(`보내지 못한 요청(VU 부족) ${m.dropped_iterations.values.count}`);
  return lines.join('\n') + '\n';
}
