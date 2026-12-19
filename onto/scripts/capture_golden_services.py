#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""S0 服务层金标准抓取：从旧栈 HTTP 服务（T1/T2/T3/外部桩/MCP）抓取
只读端点的规范化响应，落盘为迁移差分基线。严格只读，不触发写状态动作。

补充 capture_golden.py（SPARQL 层）未覆盖的服务层接口。
写状态端点（执行动作/卡片提交取消）输出依赖前置状态与时间，
不适合逐字段差分，另见 docs/migration/Phase2-需求边界.md。

用法：python D:/My_play/业务本体mcp研究/onto/scripts/capture_golden_services.py
输出：D:/My_play/业务本体mcp研究/onto/docs/migration/baseline/svc-*.json
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

ROOT = r"D:\My_play\业务本体mcp研究"
SRC = ROOT
OUT = os.path.join(ROOT, "onto", "docs", "migration", "baseline")
T1 = "http://127.0.0.1:7301"
T2 = "http://127.0.0.1:7302"
T3 = "http://127.0.0.1:7303"
EXT = {7311: "contract", 7312: "fund", 7313: "acceptance", 7314: "fund"}

# T2 固定测试身份（与 test_t2_service.py 一致，tokenJti 映射 role-A）
TOKEN_A = "jti-owner01-a1b2c3"
OP = "u-owner01"


def call(url, body=None, method=None, timeout=30):
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(
        url, data=data, method=method or ("POST" if data else "GET"),
        headers={"Content-Type": "application/json; charset=utf-8"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, json.loads(r.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "replace")
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw[:500]}


def normalize(obj):
    """去掉每次运行必变的字段，保留可差分结构。"""
    if not isinstance(obj, dict):
        return obj
    out = dict(obj)
    for k in ("elapsedMs", "capturedAt", "ts", "timestamp", "requestId"):
        out.pop(k, None)
    return out


def capture(name, desc, url, body=None, method=None, strip=()):
    t0 = time.time()
    try:
        st, raw = call(url, body, method)
        payload = {
            "group": name,
            "description": desc,
            "endpoint": url,
            "capturedAt": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
            "elapsedMs": int((time.time() - t0) * 1000),
            "status": st,
            "request": body,
            "response": normalize(raw),
        }
        for k in strip:
            payload["response"].pop(k, None) if isinstance(payload["response"], dict) else None
        flag = "OK" if st == 200 else "HTTP%d" % st
    except Exception as e:  # noqa
        payload = {
            "group": name, "description": desc, "endpoint": url,
            "capturedAt": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
            "error": "%s: %s" % (type(e).__name__, e),
        }
        flag = "ERROR"
    path = os.path.join(OUT, name + ".json")
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(payload, f, ensure_ascii=False, indent=2)
    print("[%-7s] %-30s %s" % (flag, name, desc))
    return flag == "OK"


EXT_FACT_ID = "8"   # 内部序号；project_id=8 在 contract/first/acceptance/final 四域均有事实


def mcp_handshake():
    """MCP stdio 握手：initialize → tools/list → resources/list，仅能力声明。"""
    srv = os.path.join(SRC, "graphdb", "mcp_server.py")
    env = dict(os.environ)
    p = subprocess.Popen([sys.executable, srv], stdin=subprocess.PIPE,
                         stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                         text=True, encoding="utf-8", env=env, bufsize=1)
    result = {}

    def send(obj):
        p.stdin.write(json.dumps(obj, ensure_ascii=False) + "\n")
        p.stdin.flush()

    def recv():
        line = p.stdout.readline()
        if not line:
            return None
        try:
            return json.loads(line)
        except Exception:
            return None

    try:
        send({"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {
            "protocolVersion": "2024-11-05", "capabilities": {},
            "clientInfo": {"name": "golden-capture", "version": "1.0"}}})
        init = recv()
        if init and "result" in init:
            result["initialize"] = normalize(init["result"])
        send({"jsonrpc": "2.0", "method": "notifications/initialized"})
        send({"jsonrpc": "2.0", "id": 2, "method": "tools/list", "params": {}})
        tools = recv()
        if tools and "result" in tools:
            result["tools"] = tools["result"].get("tools", [])
        send({"jsonrpc": "2.0", "id": 3, "method": "resources/list", "params": {}})
        res = None
        for _ in range(5):
            res = recv()
            if res and res.get("id") == 3:
                break
        if res and "result" in res:
            result["resources"] = res["result"].get("resources", [])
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
    payload = {
        "group": "svc-mcp-handshake",
        "description": "MCP 能力声明（协议握手/工具清单/资源模板）",
        "endpoint": "stdio:mcp_server.py",
        "capturedAt": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
        "result": result,
    }
    path = os.path.join(OUT, "svc-mcp-handshake.json")
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(payload, f, ensure_ascii=False, indent=2)
    n_tool = len(result.get("tools", []))
    n_res = len(result.get("resources", []))
    print("[%-7s] %-30s tools=%d resources=%d" % ("OK" if result else "ERROR",
                                                  "svc-mcp-handshake", n_tool, n_res))
    return bool(result)


def main():
    os.makedirs(OUT, exist_ok=True)
    ok = total = 0

    # T1 只读
    total += 1; ok += capture("svc-t1-health", "T1 健康检查/版本声明", T1 + "/health")
    q_t1 = ("PREFIX pm: <http://example.org/pmg#>\n"
            "SELECT ?a ?n WHERE { ?a a pm:Action . OPTIONAL { ?a pm:actionName ?n } } ORDER BY ?a LIMIT 20")
    total += 1; ok += capture("svc-t1-context", "T1 上下文查询（动作清单）", T1 + "/context", {"sparql": q_t1})

    # T2 只读（含角色准入）
    total += 1; ok += capture("svc-t2-health", "T2 健康检查/角色声明", T2 + "/health")
    q_t2 = "SELECT (COUNT(*) AS ?c) WHERE { ?s a <http://example.org/pmg#Project> }"
    total += 1; ok += capture("svc-t2-instances", "T2 实例查询（role-A 准入）", T2 + "/instances",
                              {"sparql": q_t2, "operatorId": OP, "tokenJti": TOKEN_A})

    # T3 只读
    total += 1; ok += capture("svc-t3-health", "T3 健康检查/动作计数", T3 + "/health")
    total += 1; ok += capture("svc-t3-actions", "T3 能力目录（宿主发现入口）", T3 + "/pmg/kinetic/v1/actions")
    total += 1; ok += capture("svc-t3-cards-open", "T3 开放卡列表（只读）",
                              T3 + "/pmg/kinetic/v1/cards?operator=%s&state=open" % OP)

    # 外部桩 GET /facts/{id}（只读，id 为内部序号）
    for port, domain in EXT.items():
        total += 1
        ok += capture("svc-ext-%d" % port, "外部桩 %s 事实查询(project_id=%s)" % (domain, EXT_FACT_ID),
                      "http://127.0.0.1:%d/facts/%s" % (port, EXT_FACT_ID))

    # MCP 握手
    total += 1; ok += mcp_handshake()

    print("\n服务层金标准抓取：%d/%d 成功，输出目录 %s" % (ok, total, OUT))
    return 0 if ok == total else 2


if __name__ == "__main__":
    sys.exit(main())
