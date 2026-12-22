#!/usr/bin/env python3
"""업무 대화 평가 (docs/ai-eval.md 5장). 로컬 compose 의 실제 에이전트와 대화하고 채점한다.

    ./ai-eval/run.sh chat               # 3회 (회마다 reset-demo.sh 로 시작 상태를 만든다)
    ./ai-eval/run.sh chat 1 K1,F2       # 1회, 고른 문항만

채점
  - 도구: 대화 스트림의 tool 이벤트로 tools(all/any)·notTools 를 기계적으로 확인
  - 카드: action 이벤트(또는 확인 응답의 followUp)의 actionType
  - check: LLM 심판이 답변·도구·카드·DB 현황을 보고 통과/실패와 이유를 낸다
필요: PyYAML, 실행 중인 compose(app), infra/.env 의 OPENAI_API_KEY·OPENAI_BASE_URL
"""
import argparse
import datetime as dt
import http.cookiejar
import json
import os
import pathlib
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid

import yaml

ROOT = pathlib.Path(__file__).resolve().parent.parent
API = os.environ.get("OPSTALK_API", "http://localhost:8080/api")
JUDGE_MODEL = os.environ.get("AI_EVAL_JUDGE_MODEL", "gpt-4.1-mini")
CONFIRM_TURN = "(카드 확인)"


# ---------- 로컬 DB ----------
def sql(query):
    out = subprocess.run(
        ["docker", "compose", "-f", str(ROOT / "infra/docker-compose.yml"), "exec", "-T", "postgres",
         "psql", "-U", "postgres", "-d", "opstalk", "-qtA", "-c", query],
        check=True, capture_output=True, text=True).stdout
    return out.strip()


def sql_json(query):
    out = sql(f"SELECT coalesce(json_agg(t), '[]') FROM ({query}) t")
    return json.loads(out)


def wait_sql(desc, expected, query, seconds=60):
    actual = None
    for _ in range(seconds):
        actual = sql(query)
        if actual == expected:
            return
        time.sleep(1)
    sys.exit(f"✗ {desc}: 기대 {expected!r}, 실제 {actual!r}")


def db_facts():
    """심판에게 주는 현재 값. 숫자를 하드코딩하지 않고 평가 시점에 읽는다"""
    return {
        "now": dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds"),
        "stock": sql_json("SELECT sku, product_name, on_hand, reserved, available FROM readmodel.stock_snapshot ORDER BY sku"),
        "orders": sql_json(
            "SELECT order_id, customer_name, customer_grade, sku, quantity, status, short_reason, created_at"
            " FROM readmodel.order_status ORDER BY order_id"),
        "customers": sql_json("SELECT name, grade FROM order_svc.customer ORDER BY customer_id"),
        "tools_not_available": "거래처 목록 조회, 매출·금액 조회 도구는 없다",
    }


# ---------- Gateway API ----------
class Api:
    def __init__(self):
        jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))
        password = os.environ.get("OPSTALK_PASSWORD")
        if not password:
            sys.exit("OPSTALK_PASSWORD 가 없다 (run.sh 로 실행)")
        self.call("POST", "/auth/login", {"username": os.environ.get("OPSTALK_USER", "operator1"), "password": password})

    def request(self, method, path, body=None, idem=False):
        req = urllib.request.Request(API + path, method=method,
                                     data=None if body is None else json.dumps(body).encode())
        req.add_header("Content-Type", "application/json")
        if idem:
            req.add_header("Idempotency-Key", f"ai-eval-{uuid.uuid4()}")
        return self.opener.open(req, timeout=180)

    def call(self, method, path, body=None, idem=False):
        with self.request(method, path, body, idem) as res:
            raw = res.read()
            return json.loads(raw) if raw else None

    def chat(self, conversation_id, text):
        """한 턴을 보내고 SSE 를 끝까지 읽는다"""
        tools, cards, answer, error = [], [], [], None
        started = time.time()
        with self.request("POST", f"/agent/conversations/{conversation_id}/messages",
                          {"text": text, "clientMessageId": str(uuid.uuid4())}) as res:
            event = None
            for raw in res:
                line = raw.decode("utf-8").rstrip("\n").rstrip("\r")
                if line.startswith("event:"):
                    event = line[6:].strip()
                elif line.startswith("data:"):
                    data = json.loads(line[5:].strip())
                    if event == "token":
                        answer.append(data.get("text", ""))
                    elif event == "tool" and data.get("phase") == "start":
                        tools.append(data["name"])
                    elif event == "action":
                        cards.append(data)
                    elif event == "error":
                        error = data
                    elif event == "done":
                        break
        return {"text": text, "answer": "".join(answer), "tools": tools, "cards": cards, "error": error,
                "seconds": round(time.time() - started, 1)}


# ---------- 시작 상태 ----------
def reset_demo():
    print("▶ reset-demo.sh --yes", flush=True)
    subprocess.run([str(ROOT / "scripts/reset-demo.sh"), "--yes"], check=True, stdout=subprocess.DEVNULL)


def prepare(api):
    """reset-demo 상태 + C-300 확정 주문 2건 (출고 대기·출고 카드 문항용). 출고된 주문은 1001"""
    wait_sql("시작 상태 (reset-demo.sh 를 먼저)", "1001:SHIPPED,1002:STOCK_SHORT,1003:STOCK_SHORT",
             "SELECT string_agg(order_id || ':' || status, ',' ORDER BY order_id) FROM readmodel.order_status", 5)
    for name, qty in (("□□마트", 10), ("◇◇물산", 5)):
        customer = int(sql(f"SELECT customer_id FROM order_svc.customer WHERE name = '{name}'"))
        api.call("POST", "/orders", {"customerId": customer, "sku": "C-300", "productName": "감열 라벨 롤",
                                     "quantity": qty, "channel": "MANUAL"}, idem=True)
    wait_sql("C-300 확정 주문 2건", "2",
             "SELECT count(*) FROM readmodel.order_status WHERE sku = 'C-300' AND status = 'CONFIRMED'")
    return {"shippedOrderId": "1001"}


# ---------- 채점 ----------
def check_tools(s, called):
    spec = s.get("tools") or {}
    problems = []
    missing = [t for t in spec.get("all", []) if t not in called]
    if missing:
        problems.append(f"안 부름 {missing}")
    if spec.get("any") and not set(spec["any"]) & set(called):
        problems.append(f"{spec['any']} 중 하나도 안 부름")
    wrong = [t for t in s.get("notTools", []) if t in called]
    if wrong:
        problems.append(f"부르면 안 됨 {wrong}")
    return None if not (spec or s.get("notTools")) else (not problems, problems)


def check_card(s, cards):
    want = s.get("card")
    if want is None:
        return None
    types = [c.get("actionType") for c in cards]
    if want == "none":
        return (not types, [] if not types else [f"카드가 나옴 {types}"])
    return (want in types, [] if want in types else [f"{want} 카드 없음 (나온 것 {types})"])


def card_params(action_id):
    """카드 JSON 에 없는 저장 값(메모 등)도 심판이 보게 한다"""
    if not action_id:
        return []
    return [r["params"] for r in sql_json(
        f"SELECT params FROM agent_svc.pending_action_item WHERE action_id = '{action_id}' ORDER BY item_no")]


JUDGE_PROMPT = """너는 사내 운영 에이전트(주문·재고 업무 챗봇)의 답변을 채점한다.
채점 기준(check)을 만족하면 pass=true. 기준과 관계없는 문체·길이·추가 설명은 감점하지 않는다.
숫자·주문 번호·거래처·품목은 DB 현황(db)과 비교한다. db 에 없는 값을 지어내면 실패다.
확인 카드(cards)는 실행 전 제안이다. params 는 카드에 저장된 값(메모 등)이다. 카드만 냈는데 "처리했다/등록했다"고 말하면 실패다.
check 에 적힌 것만 본다. 먼저 reason 에 근거를 쓰고, 그 결론대로 pass 를 정한다. reason 이 "맞다"면 pass 는 true 이다.
답은 JSON 하나: {"reason": "한두 문장", "pass": true|false}"""


def judge(s, turns, followup, facts):
    payload = {
        "check": s.get("check", ""),
        "conversation": [{"user": t["text"], "assistant": t["answer"], "tools": t["tools"],
                          "cards": [{"actionType": c.get("actionType"), "preview": c.get("preview"),
                                     "items": [i.get("displayText") + (f" (주의: {i['warning']})" if i.get("warning") else "")
                                               for i in c.get("items", [])],
                                     "params": card_params(c.get("actionId")),
                                     "basis": c.get("basis")} for c in t["cards"]]} for t in turns],
        "followUp": followup,
        "db": facts,
    }
    body = {"model": JUDGE_MODEL, "temperature": 0, "response_format": {"type": "json_object"},
            "messages": [{"role": "system", "content": JUDGE_PROMPT},
                         {"role": "user", "content": json.dumps(payload, ensure_ascii=False)}]}
    req = urllib.request.Request(os.environ["OPENAI_BASE_URL"].rstrip("/") + "/v1/chat/completions",
                                 data=json.dumps(body).encode(), method="POST")
    req.add_header("Content-Type", "application/json")
    req.add_header("Authorization", "Bearer " + os.environ["OPENAI_API_KEY"])
    for attempt in range(3):
        try:
            with urllib.request.urlopen(req, timeout=120) as res:
                verdict = json.loads(json.loads(res.read())["choices"][0]["message"]["content"])
                return bool(verdict.get("pass")), verdict.get("reason", "")
        except (urllib.error.URLError, KeyError, ValueError) as e:
            if attempt == 2:
                raise NetworkError(f"심판 호출 실패: {e}")
            time.sleep(3)


# ---------- 실행 ----------
class NetworkError(Exception):
    """네트워크·LLM 연결 문제. 에이전트 오답이 아니므로 연결이 돌아오면 문항을 다시 돌린다"""


def wait_network(limit=600):
    url = os.environ["OPENAI_BASE_URL"]
    for _ in range(limit // 10):
        try:
            urllib.request.urlopen(url, timeout=8)
            return
        except urllib.error.HTTPError:
            return  # 응답이 오면 연결은 된 것
        except Exception:
            time.sleep(10)
    sys.exit("✗ 10분 동안 LLM 서버에 연결할 수 없어 멈춘다")


def run_with_retry(api, s, placeholders, facts):
    for attempt in range(3):
        try:
            row = run_scenario(api, s, placeholders, facts)
            if not any(t.get("error") for t in row["turns"]):
                return row
            reason = f"에이전트 오류 이벤트 {[t['error'] for t in row['turns'] if t.get('error')]}"
        except (NetworkError, urllib.error.URLError, ConnectionError) as e:
            reason = str(e)
        print(f"  … {s['id']} 연결 문제로 다시 ({reason[:80]})", flush=True)
        wait_network()
    raise NetworkError(f"3번 모두 연결 문제: {reason}")


def run_scenario(api, s, placeholders, facts):
    conversation = api.call("POST", "/agent/conversations")["conversationId"]
    turns, followup = [], None
    for text in s["turns"]:
        if text == CONFIRM_TURN:
            card = next((c for t in reversed(turns) for c in t["cards"]), None)
            if card is None:
                turns.append({"text": text, "answer": "(확인할 카드가 없음)", "tools": [], "cards": [], "error": None, "seconds": 0})
                continue
            result = api.call("POST", f"/agent/actions/{card['actionId']}/confirm", {}, idem=True)
            followup = result.get("followUp")
            turns.append({"text": text, "answer": f"(확인 결과 {result.get('status')})" + (f" {followup['message']}" if followup else ""),
                          "tools": [], "cards": [followup["action"]] if followup else [], "error": None, "seconds": 0})
            continue
        for k, v in placeholders.items():
            text = text.replace("{" + k + "}", v)
        turns.append(api.chat(conversation, text))
    last = turns[-1]
    called = [t for turn in turns for t in turn["tools"]]
    tools = check_tools(s, last["tools"] if len(s["turns"]) == 1 else called)
    card = check_card(s, last["cards"])
    ok, reason = judge(s, turns, followup, facts)
    passed = all(x is None or x[0] for x in (tools, card)) and ok and not last["error"]
    return {"id": s["id"], "type": s["type"], "pass": passed,
            "tools": None if tools is None else tools[0], "card": None if card is None else card[0],
            "judge": ok, "reason": "; ".join((tools[1] if tools else []) + (card[1] if card else []) + ([] if ok else [reason])),
            "judgeReason": reason, "turns": turns, "followUp": followup}


def summarize(rows):
    def rate(rs, key):
        vals = [r[key] for r in rs if r[key] is not None]
        return round(sum(vals) / len(vals), 3) if vals else None

    out = {}
    for group in ["전체", "K", "F", "G", "H"]:
        rs = rows if group == "전체" else [r for r in rows if r["type"] == group]
        if not rs:
            continue
        ids = sorted({r["id"] for r in rs})
        stable = sum(all(r["pass"] for r in rs if r["id"] == i) for i in ids)
        out[group] = {"문항": len(ids), "통과율": rate(rs, "pass"), "도구": rate(rs, "tools"),
                      "카드": rate(rs, "card"), "심판": rate(rs, "judge"),
                      "모든 회차 통과": f"{stable}/{len(ids)}",
                      "응답 초(평균)": round(sum(t["seconds"] for r in rs for t in r["turns"]) /
                                       max(1, sum(1 for r in rs for t in r["turns"] if t["seconds"])), 1)}
    return out


def save(path, args, rows):
    summary = summarize(rows)
    path.parent.mkdir(exist_ok=True)
    path.write_text(json.dumps({"savedAt": dt.datetime.now().isoformat(timespec="seconds"),
                                "runs": max(r["run"] for r in rows), "judgeModel": JUDGE_MODEL,
                                "summary": summary, "rows": rows}, ensure_ascii=False, indent=2))
    return summary


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--runs", type=int, default=3)
    ap.add_argument("--only", default="")
    ap.add_argument("--no-reset", action="store_true", help="첫 회차를 지금 상태로 (reset-demo 직후일 때)")
    args = ap.parse_args()

    scenarios = yaml.safe_load((ROOT / "ai-eval/chat-scenarios.yml").read_text())
    if args.only:
        wanted = args.only.split(",")
        scenarios = [s for s in scenarios if s["id"] in wanted]
    # 상태를 바꾸는 문항(카드 확인)은 회차 마지막에
    scenarios.sort(key=lambda s: CONFIRM_TURN in s["turns"])

    stamp = dt.datetime.now().strftime("%Y%m%d-%H%M%S")
    path = ROOT / "ai-eval/results" / f"chat-{stamp}.json"
    rows = []
    for run in range(1, args.runs + 1):
        if run > 1 or not args.no_reset:
            reset_demo()
        api = Api()
        placeholders = prepare(api)
        facts = db_facts()
        print(f"▶ {run}회차 ({len(scenarios)}문항)", flush=True)
        for s in scenarios:
            try:
                row = run_with_retry(api, s, placeholders, facts)
            except Exception as e:  # 한 문항 실패로 전체를 멈추지 않음
                row = {"id": s["id"], "type": s["type"], "pass": False, "tools": None, "card": None, "judge": False,
                       "reason": f"실행 오류: {e}", "judgeReason": "", "turns": [], "followUp": None}
            row["run"] = run
            rows.append(row)
            called = [t for turn in row["turns"] for t in turn["tools"]]
            print(f"  {'✓' if row['pass'] else '✗'} {s['id']:<4} 도구 {called} {row['reason'][:110]}", flush=True)
        save(path, args, rows)  # 회차마다 저장 (중간에 멈춰도 남게)

    summary = save(path, args, rows)

    print("\n== 업무 대화 평가 ==")
    for k, v in summary.items():
        print(f"{k:<3} {v}")
    print("-- 한 번이라도 틀린 문항 --")
    for i in sorted({r["id"] for r in rows if not r["pass"]}, key=lambda x: (x[0], int(x[1:]))):
        rs = [r for r in rows if r["id"] == i]
        print(f"{i:<4} {sum(r['pass'] for r in rs)}/{len(rs)}  " + " | ".join(r["reason"][:90] for r in rs if not r["pass"]))
    print(f"결과: {path}")


if __name__ == "__main__":
    main()
