#!/usr/bin/env python3
"""L2 결과 JSON 으로 단계별 표를 만든다. 각 단계의 유지 구간 뒤쪽 100초를 Prometheus 에서 잰다.

    python3 load-test/report.py load-test/results/l2-ramp-<시각>.json
"""
import json
import sys
import urllib.parse
import urllib.request

PROM = 'http://localhost:9090'
W = '100s'  # 단계 유지 120초 중 앞 20초(출렁임)를 뺀 구간
ROUTE = 'routeId="order",httpMethod="POST"'
QUERIES = [
    ('등록 처리 /s', f'sum(rate(spring_cloud_gateway_requests_seconds_count{{{ROUTE}}}[{W}]))', 1, '{:.1f}'),
    ('등록 p95 ms', f'histogram_quantile(0.95, sum by (le) (rate(spring_cloud_gateway_requests_seconds_bucket{{{ROUTE}}}[{W}])))', 1000, '{:.0f}'),
    ('5xx %', f'100 * sum(rate(spring_cloud_gateway_requests_seconds_count{{{ROUTE},httpStatusCode=~"5.."}}[{W}]) or vector(0)) / sum(rate(spring_cloud_gateway_requests_seconds_count{{{ROUTE}}}[{W}]))', 1, '{:.2f}'),
    ('Saga 처리 /s', f'sum(rate(opstalk_order_saga_seconds_count[{W}]))', 1, '{:.1f}'),
    ('Saga p95 s', f'histogram_quantile(0.95, sum by (le) (rate(opstalk_order_saga_seconds_bucket[{W}])))', 1, '{:.2f}'),
    ('미발행 최대', f'max(max_over_time(opstalk_outbox_unpublished{{application="order-service"}}[{W}]))', 1, '{:.0f}'),
    ('outbox 대기 최대 s', f'max(max_over_time(opstalk_outbox_oldest_age_seconds[{W}]))', 1, '{:.1f}'),
    ('커넥션 대기 최대', f'max(max_over_time(hikaricp_connections_pending{{application="order-service"}}[{W}]))', 1, '{:.0f}'),
    ('주문 CPU %', f'100 * avg(avg_over_time(process_cpu_usage{{application="order-service"}}[{W}]))', 1, '{:.0f}'),
]


def query(q, at):
    url = f'{PROM}/api/v1/query?' + urllib.parse.urlencode({'query': q, 'time': at})
    res = json.load(urllib.request.urlopen(url))['data']['result']
    return float(res[0]['value'][1]) if res else float('nan')


def main(path):
    data = json.load(open(path))
    s = data['setup']
    start = s['startedAt'] / 1000
    finished = data['finishedAt']
    print(f"| 초당 목표 | {' | '.join(q[0] for q in QUERIES)} |")
    print('|' + '---|' * (len(QUERIES) + 1))
    for i, rate in enumerate(s['steps']):
        end = start + (i + 1) * (s['rampS'] + s['holdS'])
        if end > _epoch(finished) + 5:
            break  # 중단돼 끝까지 가지 못한 단계
        cells = [fmt.format(query(q, end) * scale) for _, q, scale, fmt in QUERIES]
        print(f'| {rate} | ' + ' | '.join(cells) + ' |')


def _epoch(iso):
    from datetime import datetime
    return datetime.fromisoformat(iso.replace('Z', '+00:00')).timestamp()


if __name__ == '__main__':
    main(sys.argv[1])
