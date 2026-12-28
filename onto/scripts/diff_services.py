#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T4-2b 服务层差分：12 组只读金标准（baseline/svc-*.json）在新栈重放并逐字段比对。

覆盖：
  - T1 :7301 /health、/context
  - T2 :7302 /health、/instances
  - T3 :7303 /health、/onto/actions、/onto/cards?operator&state
  - 外部桩 :7311 /{domain}/facts/8（contract/first/acceptance/final）
  - MCP 握手（stdio：java -jar onto/app/onto_mcp.jar，initialize/tools/list/resources/list）

动态字段处置（书面口径，见 差分报告.md）：
  - 计时字段 elapsedMs/capturedAt/ts/timestamp/requestId 统一剔除。
  - 外部桩回执 receivedAt 为接收时刻时间戳（每次不同），归一为 <TIMESTAMP>。
  - T2 实例查询 regNo 为每次请求随机生成的注册号（26 位大写十六进制），
    校验格式后归一为 <REGNO>。
  - 健康检查中仓储端点地址随迁移变更（旧 GraphDB :7200 pmg-def/pmg-vkg →
    新 Fuseki :3030/onto_def/sparql、Ontop :8080/sparql），归一为 <DEF_ENDPOINT>/<VKG_ENDPOINT>。
  - T3 /health 的 logRows/openCards、T3 开放卡列表为运行时动态值：
    静态字段逐字段一致，动态字段按不变量校验（类型/范围/count==len(cards)/卡片 state=="open"）。
  - 写端点不在本脚本逐字段差分范围（Phase 2 决策 3），契约与不变量由 JUnit
    契约测试（OntoActionsTest L4/L5、OntoConnectorsTest、McpServerTest）保证。

宿主三要素（X-Onto-User-Id / X-Onto-Session-Id / X-Onto-Trace-Id）：
  - 新版服务对查询与外部桩统一 fail-closed 校验三要素；金标准 request 同级的 headers 字段
    记录重放用三要素，重放时原样带入（脚本不兜底补头，缺失即按协议 400 暴露基线缺口）。
  - 外部桩回执按 (user, session, trace, domain, projectId) 隔离，固定用
    u-owner01 / golden-session / golden-trace；环境重建导致回执缺失时，执行
    onto/tests/fixtures/seed-golden-ext.sql 幂等回灌（走 sp_event_append，审计链自洽）。

用法：python onto/scripts/diff_services.py
退出码：0=12/12 一致；2=存在 FAIL。
"""
import json
import os
import re
import subprocess
import sys

import urllib.error
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
REPO = os.path.dirname(ROOT)
OUT = os.path.join(ROOT, "tests", "baseline")
JAR = os.path.join(ROOT, "app", "onto_mcp.jar")

NAMES = [
    "svc-t1-health", "svc-t1-context", "svc-t2-health", "svc-t2-instances",
    "svc-t3-health", "svc-t3-actions", "svc-t3-cards-open",
    "svc-ext-7311", "svc-ext-7312", "svc-ext-7313", "svc-ext-7314",
    "svc-mcp-handshake",
]

DROP_KEYS = {"elapsedMs", "capturedAt", "ts", "timestamp", "requestId"}
REGNO_RE = re.compile(r"^[0-9A-F]{26}$")
URL_MASKS = [
    (re.compile(r"^http://127\.0\.0\.1:(7200/repositories/pmg-def|3030/onto_def/sparql)$"), "<DEF_ENDPOINT>"),
    (re.compile(r"^http://127\.0\.0\.1:(7200/repositories/pmg-vkg|8080/sparql|7302/sparql)$"), "<VKG_ENDPOINT>"),
]


def call(url, body=None, headers=None, timeout=30):
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
    hdrs = {"Content-Type": "application/json; charset=utf-8"}
    if headers:
        hdrs.update(headers)
    req = urllib.request.Request(
        url, data=data, method="POST" if data else "GET", headers=hdrs)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, json.loads(r.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")[:400]
    except Exception as e:  # noqa
        return 0, str(e)


def norm(obj, name=""):
    """归一动态字段：剔除计时键、打码 receivedAt/regNo/仓储端点 URL。"""
    if isinstance(obj, list):
        return [norm(x, name) for x in obj]
    if isinstance(obj, dict):
        out = {}
        for k, v in obj.items():
            if k in DROP_KEYS:
                continue
            if k == "receivedAt" and isinstance(v, str):
                out[k] = "<TIMESTAMP>"
                continue
            if k == "regNo" and isinstance(v, str):
                if REGNO_RE.match(v):
                    out[k] = "<REGNO>"
                else:
                    out[k] = "INVALID_REGNO:" + v
                continue
            nv = norm(v, name)
            if isinstance(nv, str):
                for pat, token in URL_MASKS:
                    if pat.match(nv):
                        nv = token
                        break
            out[k] = nv
        return out
    return obj


def first_diff(a, b, path="$"):
    if type(a) is not type(b):
        return "%s 类型不同: %s vs %s" % (path, type(a).__name__, type(b).__name__)
    if isinstance(a, dict):
        ka, kb = set(a), set(b)
        if ka != kb:
            return "%s 键不同: 仅金标准=%s 仅新栈=%s" % (path, sorted(ka - kb), sorted(kb - ka))
        for k in a:
            d = first_diff(a[k], b[k], path + "." + k)
            if d:
                return d
        return None
    if isinstance(a, list):
        if len(a) != len(b):
            return "%s 长度不同: 旧 %d 新 %d" % (path, len(a), len(b))
        for i, (x, y) in enumerate(zip(a, b)):
            d = first_diff(x, y, "%s[%d]" % (path, i))
            if d:
                return d
        return None
    if a != b:
        return "%s 值不同: 旧 %r 新 %r" % (path, a, b)
    return None


def check_http(name, gold):
    url = gold["endpoint"]
    req = gold.get("request")
    st, resp = call(url, req, gold.get("headers"))
    if st != gold.get("status", 200):
        return False, "HTTP %s（期望 %s）：%s" % (st, gold.get("status"), str(resp)[:100])

    # 动态端点：按不变量口径校验
    if name == "svc-t3-health":
        g = gold["response"]
        r = resp
        if not isinstance(r, dict):
            return False, "响应非对象"
        for k in ("ok", "actions", "base"):
            if r.get(k) != g[k]:
                return False, first_diff(g.get(k), r.get(k), "$.response." + k)
        lr, oc = r.get("logRows"), r.get("openCards")
        if not (isinstance(lr, int) and isinstance(oc, int)):
            return False, "logRows/openCards 非整数: %r/%r" % (lr, oc)
        if lr < g["logRows"] or oc < 0 or oc > lr:
            return False, "动态值越界: logRows=%s（金标准 %s）openCards=%s" % (lr, g["logRows"], oc)
        extra = set(r) - set(g) - DROP_KEYS
        if extra:
            return False, "多余字段: %s" % sorted(extra)
        return True, "静态一致；动态 logRows=%d（≥%d）openCards=%d" % (lr, g["logRows"], oc)

    if name == "svc-t3-cards-open":
        g = gold["response"]
        r = resp
        if not isinstance(r, dict):
            return False, "响应非对象"
        rn = norm(r)
        if set(rn) != set(g):
            return False, "键不同: 旧 %s 新 %s" % (sorted(g), sorted(rn))
        if rn.get("state") != g.get("state"):
            return False, "state 不同: 旧 %r 新 %r" % (g.get("state"), rn.get("state"))
        cards = rn.get("cards")
        if not isinstance(cards, list) or rn.get("count") != len(cards):
            return False, "count 与 cards 长度不一致: count=%r len=%s" % (
                rn.get("count"), len(cards) if isinstance(cards, list) else None)
        for i, c in enumerate(cards):
            if not isinstance(c, dict) or c.get("state") != "open":
                return False, "cards[%d] 非 open 视图" % i
        return True, "state=open；count=%d==len(cards)；动态列表（当前 %d 张）" % (len(cards), len(cards))

    g = norm(gold["response"], name)
    n = norm(resp, name)
    d = first_diff(g, n, "$.response")
    if d:
        return False, d
    note = "status=%s 逐字段一致" % st
    if name == "svc-t2-instances":
        note += "（regNo 26 位大写 hex 已归一）"
    if name.startswith("svc-ext-"):
        note += "（receivedAt 已归一）"
    if name in ("svc-t1-health", "svc-t2-health"):
        note += "（仓储端点 URL 已归一）"
    return True, note


def mcp_handshake(gold):
    """驱动新栈 onto_mcp.jar 做 stdio 握手，与金标准 result 整体比对。"""
    if not os.path.isfile(JAR):
        return False, "缺少 %s" % JAR
    p = subprocess.Popen(
        ["java", "-jar", JAR], cwd=REPO,
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
        text=True, encoding="utf-8", bufsize=1)
    try:
        def send(o):
            p.stdin.write(json.dumps(o, ensure_ascii=False) + "\n")
            p.stdin.flush()

        def recv_until(want_id, limit=30):
            for _ in range(limit):
                line = p.stdout.readline()
                if not line:
                    return None
                try:
                    o = json.loads(line)
                except Exception:
                    continue
                if o.get("id") == want_id:
                    return o
            return None

        send({"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {
            "protocolVersion": "2024-11-05", "capabilities": {},
            "clientInfo": {"name": "golden-diff", "version": "1.0"}}})
        init = recv_until(1)
        send({"jsonrpc": "2.0", "method": "notifications/initialized"})
        send({"jsonrpc": "2.0", "id": 2, "method": "tools/list", "params": {}})
        tools = recv_until(2)
        send({"jsonrpc": "2.0", "id": 3, "method": "resources/list", "params": {}})
        res = recv_until(3)
        if not (init and tools and res):
            return False, "握手响应缺失 init=%s tools=%s resources=%s" % (
                bool(init), bool(tools), bool(res))
        got = {
            "initialize": init.get("result"),
            "tools": (tools.get("result") or {}).get("tools"),
            "resources": (res.get("result") or {}).get("resources"),
        }
        d = first_diff(gold["result"], got, "$.result")
        if d:
            return False, d
        return True, "initialize/tools(6)/resources(2) 与金标准一致"
    finally:
        try:
            p.stdin.close()
        except Exception:
            pass
        p.terminate()
        try:
            p.wait(timeout=5)
        except Exception:
            p.kill()


def main():
    ok = fail = 0
    rows = []
    for name in NAMES:
        path = os.path.join(OUT, name + ".json")
        if not os.path.isfile(path):
            fail += 1
            rows.append((name, "FAIL", "缺少金标准 %s" % path))
            continue
        gold = json.load(open(path, encoding="utf-8"))
        if name == "svc-mcp-handshake":
            good, note = mcp_handshake(gold)
        else:
            good, note = check_http(name, gold)
        if good:
            ok += 1
            rows.append((name, "OK", note))
        else:
            fail += 1
            rows.append((name, "FAIL", note))

    print("=" * 100)
    print("%-22s %-6s %s" % ("组名", "结果", "说明"))
    print("-" * 100)
    for name, status, note in rows:
        print("%-22s %-6s %s" % (name, status, note))
    print("=" * 100)
    print("T4-2b 服务层只读差分：OK=%d  FAIL=%d  总=%d" % (ok, fail, len(rows)))
    return 0 if fail == 0 else 2


if __name__ == "__main__":
    raise SystemExit(main())
