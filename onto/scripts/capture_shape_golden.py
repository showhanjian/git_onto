#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""S0 形状判据（sh:select）金标准抓取：从旧栈只读取 10 个 SPARQL 形状的 17 段规则，
在旧栈 pmg-vkg 上按原型 gate.py 口径（NOT EXISTS 改写 + SELECT $this→SELECT * + $this→?this）
求“违反项目集合”，落盘 baseline/shape-selects.json 供 T4-2a 差分使用。

- 定义来源：旧栈 GraphDB pmg-def（sh:sparql [ sh:message ; sh:select ]）。
- 实例来源：旧栈 GraphDB pmg-vkg（Ontop 虚拟库，返回 ?this 命中行）。
- 仅只读，不修改旧栈。

用法：python onto/scripts/capture_shape_golden.py
退出码：0=成功；1=失败。
"""
import json
import os
import re
import time
import urllib.error
import urllib.parse
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "docs", "migration", "baseline", "shape-selects.json")
DEF_OLD = "http://127.0.0.1:7200/repositories/pmg-def"
VKG_OLD = "http://127.0.0.1:7200/repositories/pmg-vkg"
VKG_NEW = "http://127.0.0.1:8080/sparql"
HEADERS = {"Accept": "application/sparql-results+json"}

PREFIX_BLOCK = """PREFIX pm:   <http://example.org/pmg#>
PREFIX sh:   <http://www.w3.org/ns/shacl#>
PREFIX rdf:  <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
"""

_NOT_EXISTS = re.compile(
    r"FILTER\s+NOT\s+EXISTS\s*\{((?:[^{}]|\{[^{}]*\})*)\}", re.I)


def rewrite_not_exists(sel):
    """与原型 graphdb/t3/gate.py 一致的 FILTER NOT EXISTS 改写（Ontop 不支持）。"""
    def rep(m):
        body = m.group(1).strip()
        return "OPTIONAL { %s BIND(1 AS ?__np) } FILTER(!BOUND(?__np))" % body
    return _NOT_EXISTS.sub(rep, sel)


def rule_query(select, bulk=True):
    """把形状 sh:select 片段翻成可执行查询（原型 _shape_query 同口径）。"""
    sel = rewrite_not_exists(select)
    sel = re.sub(r"SELECT\s+\$this\s+WHERE", "SELECT * WHERE", sel, flags=re.I)
    sel = sel.replace("$this", "?this" if bulk else "$this")
    if not sel.lstrip().upper().startswith("PREFIX"):
        sel = PREFIX_BLOCK + sel
    return sel


def post(endpoint, query, timeout=60):
    data = urllib.parse.urlencode({"query": query}).encode("utf-8")
    req = urllib.request.Request(endpoint, data=data, headers=HEADERS, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")[:400]


def normalize(obj):
    """规范化：删除空字符串字面量（与空聚合归一一致，Fuseki/Ontop 空值归缺失），bindings 稳定排序。"""
    if not isinstance(obj, dict):
        return obj
    res = obj.get("results") or {}
    binds = res.get("bindings") or []
    norm = []
    for b in binds:
        cleaned = {}
        for k, v in b.items():
            if isinstance(v, dict) and v.get("type") == "literal" and v.get("value") == "":
                continue
            cleaned[k] = v
        norm.append(json.dumps(cleaned, sort_keys=True, ensure_ascii=False))
    norm.sort()
    return {"vars": (obj.get("head") or {}).get("vars", []), "bindings": norm}


def fetch_rules():
    q = """PREFIX sh: <http://www.w3.org/ns/shacl#>
PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
SELECT ?shape ?label ?msg ?sel WHERE {
  ?shape sh:sparql ?b .
  ?b sh:select ?sel .
  OPTIONAL { ?b sh:message ?msg }
  OPTIONAL { ?shape rdfs:label ?label }
} ORDER BY ?shape ?msg ?sel"""
    st, body = post(DEF_OLD, q)
    if st != 200:
        raise SystemExit("读取旧栈定义失败: %s %s" % (st, body))
    rules = []
    for b in body["results"]["bindings"]:
        rules.append({
            "shape": b["shape"]["value"].split("#")[-1],
            "label": b.get("label", {}).get("value", ""),
            "message": b.get("msg", {}).get("value", ""),
            "select": b["sel"]["value"],
        })
    rules.sort(key=lambda r: (r["shape"], r["message"], r["select"]))
    return rules


def main():
    rules = fetch_rules()
    if len(rules) != 17:
        raise SystemExit("形状 sh:select 段数异常：期望 17 实测 %d" % len(rules))

    out_rules = []
    for r in rules:
        q = rule_query(r["select"], bulk=True)
        st, body = post(VKG_OLD, q)
        if st != 200:
            raise SystemExit("旧栈求值失败 %s/%s: %s %s" % (r["shape"], r["message"], st, body))
        n = normalize(body)
        out_rules.append({
            "shape": r["shape"],
            "label": r["label"],
            "message": r["message"],
            "select": r["select"],
            "rewritten": q,
            "vars": n["vars"],
            "result": {"head": {"vars": n["vars"]},
                       "results": {"bindings": [json.loads(x) for x in n["bindings"]]}},
            "status": 200,
            "rowCount": len(n["bindings"]),
        })

    # 计数项目实例，作为数据快照指纹
    q = "SELECT (COUNT(*) AS ?c) WHERE { ?s a <http://example.org/pmg#Project> }"
    st, body = post(VKG_OLD, q)
    pcount = body["results"]["bindings"][0]["c"]["value"] if st == 200 else None

    doc = {
        "group": "shape-selects",
        "description": "10 个 SPARQL 形状的 17 段 sh:select，按原型 gate.py 口径（NOT EXISTS 改写、?this 汇总）在旧栈 pmg-vkg 上的违反项目集合",
        "definitionEndpoint": DEF_OLD,
        "endpoint": VKG_OLD,
        "capturedAt": time.strftime("%Y-%m-%dT%H:%M:%S"),
        "projectCount": int(pcount) if pcount is not None else None,
        "ruleCount": len(out_rules),
        "rules": out_rules,
    }
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(doc, f, ensure_ascii=False, indent=2)
        f.write("\n")
    print("已抓取形状判据金标准：%d 段，落盘 %s" % (len(out_rules), OUT))
    for r in out_rules:
        print("  %-32s %2d 行  %s" % (r["shape"], r["rowCount"], r["message"]))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
