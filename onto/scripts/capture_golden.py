#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""S0 金标准抓取：从旧栈（GraphDB pmg-def / pmg-vkg）抓取关键查询的规范化结果，
落盘为迁移差分基线。仅只读，不修改旧栈。

用法：python D:/onto/scripts/capture_golden.py
输出：D:/My_play/业务本体mcp研究/onto/docs/migration/baseline/<组名>.json
"""
import json
import os
import sys
import time
import urllib.parse
import urllib.request

DEF = "http://127.0.0.1:7200/repositories/pmg-def"
VKG = "http://127.0.0.1:7200/repositories/pmg-vkg"
ROOT = r"D:\My_play\业务本体mcp研究"
SRC = ROOT
OUT = os.path.join(ROOT, "onto", "docs", "migration", "baseline")
HEADERS = {"Accept": "application/sparql-results+json"}

# (组名, 端点, 查询文件相对路径 或 内联 query, 说明)
DEF_QUERIES = [
    ("def-all-triples", DEF, "SELECT (COUNT(*) AS ?c) WHERE { ?s ?p ?o }", "定义库三元组总数"),
    ("def-actions", DEF, os.path.join(SRC, "graphdb/queries/actions.rq"), "动作清单（MCP resources 模板）"),
    ("def-action-fields", DEF, os.path.join(SRC, "graphdb/queries/action-fields.rq"), "字段规格（MCP resources 模板，含 VALUES 占位需替换）"),
    ("def-t1-exact", DEF, os.path.join(SRC, "graphdb/queries/t1-exact.rq"), "T1 精确查询模板"),
    ("def-t1-sign-full", DEF, os.path.join(SRC, "graphdb/queries/t1-sign-flow-full.rq"), "T1 签约流程全量"),
    ("def-t1-sign-contracts", DEF, os.path.join(SRC, "graphdb/queries/t1-sign-flow-contracts.rq"), "T1 签约合同"),
    ("def-t1-sign-transitions", DEF, os.path.join(SRC, "graphdb/queries/t1-sign-flow-transitions.rq"), "T1 状态迁移"),
]
SPARQL_Q = [
    ("q1-acceptance-actions", "q1_acceptance_actions.rq"),
    ("q2-flow-overview", "q2_flow_overview.rq"),
    ("q3-transitions", "q3_transitions.rq"),
    ("q4-guard-shapes", "q4_guard_shapes.rq"),
    ("q4b-shape-logic", "q4b_shape_logic.rq"),
    ("q5-policy", "q5_policy.rq"),
    ("q6-params", "q6_params.rq"),
    ("q7-project-snapshot", "q7_project_snapshot.rq"),
    ("q8-acceptance-timeline", "q8_acceptance_timeline.rq"),
    ("q9-ready-to-complete", "q9_is_ready_to_complete.rq"),
    ("q10-acceptance-board", "q10_acceptance_board.rq"),
    ("q11-rule-violations", "q11_rule_violations.rq"),
    ("q12-first-payment-conditions", "q12_first_payment_conditions.rq"),
    ("q13-first-payment-rules", "q13_first_payment_rules.rq"),
]
VKG_QUERIES = [
    ("vkg-project-count", "SELECT (COUNT(*) AS ?c) WHERE { ?s a <http://example.org/pmg#Project> }", "项目实例数"),
    ("vkg-project-list", "PREFIX pm: <http://example.org/pmg#> SELECT ?s ?code ?name WHERE { ?s a pm:Project . OPTIONAL { ?s pm:projectCode ?code } OPTIONAL { ?s pm:projectName ?name } } ORDER BY ?s", "项目清单（内部序号 IRI + 业务编号 + 中文名）"),
]


def resolve(q):
    """若 q 是路径则读取文件内容，否则原样返回。"""
    if os.path.isfile(q):
        with open(q, encoding="utf-8") as f:
            return f.read()
    return q


def post(endpoint, query):
    data = urllib.parse.urlencode({"query": query}).encode("utf-8")
    req = urllib.request.Request(endpoint, data=data, headers=HEADERS, method="POST")
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode("utf-8"))


def normalize(obj):
    """规范化：稳定排序 bindings，便于逐字段差分。"""
    if not isinstance(obj, dict):
        return obj
    out = dict(obj)
    res = out.get("results")
    if isinstance(res, dict) and isinstance(res.get("bindings"), list):
        binds = res["bindings"]
        canonical = [json.dumps(b, sort_keys=True, ensure_ascii=False) for b in binds]
        canonical.sort()
        out["results"] = dict(res, bindings=[json.loads(c) for c in canonical])
    return out


def capture(name, endpoint, q, desc):
    query = resolve(q)
    t0 = time.time()
    try:
        raw = post(endpoint, query)
        payload = {
            "group": name,
            "endpoint": endpoint,
            "description": desc,
            "capturedAt": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
            "elapsedMs": int((time.time() - t0) * 1000),
            "query": query,
            "result": normalize(raw),
        }
        status = "OK"
        n = len(((raw.get("results") or {}).get("bindings")) or [])
    except Exception as e:  # noqa
        payload = {
            "group": name, "endpoint": endpoint, "description": desc,
            "capturedAt": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
            "query": query, "error": "%s: %s" % (type(e).__name__, e),
        }
        status, n = "ERROR", 0
    path = os.path.join(OUT, name + ".json")
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(payload, f, ensure_ascii=False, indent=2)
    print("[%-5s] %-32s rows=%-4d %s" % (status, name, n, desc))
    return status == "OK"


def main():
    os.makedirs(OUT, exist_ok=True)
    ok = 0
    total = 0
    for name, ep, q, desc in DEF_QUERIES:
        total += 1
        ok += capture(name, ep, q, desc)
    for name, fn in SPARQL_Q:
        total += 1
        ok += capture(name, DEF, os.path.join(SRC, "onto/docs/ontology/sparql", fn), "SPARQL 语料 " + fn)
    for name, q, desc in VKG_QUERIES:
        total += 1
        ok += capture(name, VKG, q, desc)
    print("\n金标准抓取：%d/%d 成功，输出目录 %s" % (ok, total, OUT))
    return 0 if ok == total else 2


if __name__ == "__main__":
    sys.exit(main())
