#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T2-3 / T4-2a 查询层差分：
  A. 查询语料金标准 23 组（def 七组 + q1–q13 共 21 组、vkg 2 组），逐字段比对。
     - def 组 → Fuseki onto_def :3030；vkg 组 → onto_instances 内嵌 VKG :7302/sparql。
     - normalize：空字符串字面量归一为缺失（GraphDB 空聚合返回 ""，Fuseki 返回未绑定）；
       bindings 稳定排序（行序按集合语义）。
     - 白名单：def-all-triples 金标准 1516（GraphDB 含 RDFS 推理）→ Fuseki 1356，
       差异 160 条已在 T2-1b 归因，标记 EXPLAINED 而非 FAIL。
  B. 形状判据 17 段 sh:select（10 个 SPARQL 形状）：
     - 金标准 baseline/shape-selects.json 为旧栈 pmg-vkg 按原型 gate.py 口径
       （NOT EXISTS 改写 + SELECT $this→SELECT * + $this→?this）求得的违反项目集合。
     - 校验新栈定义库 onto_def 的 17 段定义（shape/message/select 文本）与金标准一致。
     - 新栈内嵌 VKG :7302/sparql 重跑同口径改写查询，按状态码 + 集合语义逐字段比对。
     - 负向：原始 NOT EXISTS（未改写）在旧/新 Ontop 均 HTTP 500，由应用层改写规避，
       脚本单独报告（不计 FAIL）；语料中 SERVICE 构造数 = 0。

用法：python onto/scripts/diff_queries.py
退出码：0=无未解释差异；2=存在 FAIL。
"""
import json
import os
import re
import urllib.error
import urllib.parse
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "tests", "baseline")
DEF_NEW = "http://127.0.0.1:3030/onto_def/sparql"
VKG_NEW = "http://127.0.0.1:7302/sparql"
HEADERS = {"Accept": "application/sparql-results+json"}

# def-all-triples 的已知推理差异归因（T2-1b）
KNOWN_INFERENCE = {"def-all-triples": (1516, 1356, "GraphDB RDFS 推理 160 条，T2-1b 已归因")}
SHAPE_GOLDEN = "shape-selects.json"


def post(endpoint, query, timeout=60):
    data = urllib.parse.urlencode({"query": query}).encode("utf-8")
    req = urllib.request.Request(endpoint, data=data, headers=HEADERS, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")[:400]
    except Exception as e:  # noqa: 连接失败等
        return 0, str(e)


def normalize(obj):
    """规范化：稳定排序 bindings；仅保留 head.vars 与 results.bindings 语义字段。

    空值等价归一（T2-3 实测差异）：GraphDB 对 GROUP_CONCAT(OPTIONAL 无匹配) 返回
    空字符串 ""，Fuseki 返回未绑定（字段缺失）。二者值语义等价（空聚合），
    统一归一为缺失，避免引擎语义差异被误判为数据差异。仅作用于 literal ""，
    不改变非空值、IRI 或类型化字面量。
    """
    if not isinstance(obj, dict):
        return obj
    head = obj.get("head", {})
    vars_ = head.get("vars", []) if isinstance(head, dict) else []
    res = obj.get("results")
    binds = ((res.get("bindings") if isinstance(res, dict) else None) or [])
    norm_binds = []
    for b in binds:
        cleaned = {}
        for k, v in b.items():
            # 空字符串字面量 ↔ 未绑定，归一为缺失
            if isinstance(v, dict) and v.get("type") == "literal" and v.get("value") == "":
                continue
            cleaned[k] = v
        norm_binds.append(json.dumps(cleaned, sort_keys=True, ensure_ascii=False))
    norm_binds.sort()
    return {"vars": vars_, "bindings": norm_binds}


def group_endpoint(name):
    return VKG_NEW if name.startswith("vkg-") else DEF_NEW


def diff_query_goldens():
    """A 段：23 组查询金标准差分。返回 (ok, explained, fail, rows)。"""
    files = sorted(f for f in os.listdir(OUT) if f.endswith(".json"))
    # 只比对查询类金标准（含顶层 query 与 result 字段）；服务层与形状判据金标准由其他段处理
    query_files = []
    for f in files:
        d = json.load(open(os.path.join(OUT, f), encoding="utf-8"))
        if "query" in d and "result" in d:
            query_files.append((f[:-5], d))

    ok = explained = fail = 0
    rows = []
    for name, gold in query_files:
        q = gold["query"]
        ep = group_endpoint(name)
        st, new_raw = post(ep, q)
        if st != 200:
            fail += 1
            rows.append((name, "FAIL", "HTTP %s: %s" % (st, str(new_raw)[:80])))
            continue
        g = normalize(gold["result"])
        n = normalize(new_raw)
        if g == n:
            ok += 1
            rows.append((name, "OK", "%d rows" % len(n["bindings"])))
            continue
        # 已知推理差异白名单
        if name in KNOWN_INFERENCE:
            exp_old, exp_new, reason = KNOWN_INFERENCE[name]
            gb = g["bindings"]
            nb_ = n["bindings"]
            gv = json.loads(gb[0]).get("c", {}).get("value") if gb else None
            nv = json.loads(nb_[0]).get("c", {}).get("value") if nb_ else None
            if str(gv) == str(exp_old) and str(nv) == str(exp_new):
                explained += 1
                rows.append((name, "EXPLAINED", "金标准 %s → 新栈 %s；%s" % (gv, nv, reason)))
                continue
        fail += 1
        rows.append((name, "FAIL", "字段级差异（旧 %d rows / 新 %d rows）" % (len(g["bindings"]), len(n["bindings"]))))
    return ok, explained, fail, rows


def rewrite_not_exists(sel):
    """与原型 gate.py / Action_Control Gate 一致的 FILTER NOT EXISTS 改写。"""
    pat = re.compile(r"FILTER\s+NOT\s+EXISTS\s*\{((?:[^{}]|\{[^{}]*\})*)\}", re.I)

    def rep(m):
        return "OPTIONAL { %s BIND(1 AS ?__np) } FILTER(!BOUND(?__np))" % m.group(1).strip()
    return pat.sub(rep, sel)


def raw_query(select):
    """原始（未改写）原型口径查询：SELECT $this→SELECT *、$this→?this、补 PREFIX。"""
    sel = re.sub(r"SELECT\s+\$this\s+WHERE", "SELECT * WHERE", select, flags=re.I)
    sel = sel.replace("$this", "?this")
    if not sel.lstrip().upper().startswith("PREFIX"):
        sel = ("PREFIX pm: <http://example.org/pmg#>\n"
               "PREFIX sh: <http://www.w3.org/ns/shacl#>\n") + sel
    return sel


def diff_shape_selects():
    """B 段：17 段 sh:select 差分。返回 (ok, explained, fail, rows, neg_rows)。"""
    gold = json.load(open(os.path.join(OUT, SHAPE_GOLDEN), encoding="utf-8"))
    rules = gold["rules"]
    ok = fail = explained = 0
    rows = []

    # B0 定义一致性：新栈 onto_def 的 (shape, message, select) 集合与金标准一致
    dq = """PREFIX sh: <http://www.w3.org/ns/shacl#>
SELECT ?shape ?msg ?sel WHERE {
  ?shape sh:sparql ?b . ?b sh:select ?sel . OPTIONAL { ?b sh:message ?msg }
}"""
    st, body = post(DEF_NEW, dq)
    if st != 200:
        fail += 1
        rows.append(("定义库 onto_def 17 段", "FAIL", "HTTP %s" % st))
    else:
        new_defs = set()
        for b in body["results"]["bindings"]:
            new_defs.add((b["shape"]["value"].split("#")[-1],
                          b.get("msg", {}).get("value", ""),
                          " ".join(b["sel"]["value"].split())))
        gold_defs = set((r["shape"], r["message"], " ".join(r["select"].split())) for r in rules)
        if new_defs == gold_defs:
            ok += 1
            rows.append(("定义库 onto_def 17 段", "OK", "%d 段定义文本一致" % len(gold_defs)))
        else:
            fail += 1
            rows.append(("定义库 onto_def 17 段", "FAIL",
                         "缺失=%d 多出=%d" % (len(gold_defs - new_defs), len(new_defs - gold_defs))))

    # B1 实例求值：新栈 Ontop 重跑同口径改写查询，逐字段集合比对
    neg_rows = []
    for r in rules:
        name = "%s/%s" % (r["shape"], r["message"])
        st, body = post(VKG_NEW, r["rewritten"])
        if st != 200:
            fail += 1
            rows.append((name, "FAIL", "HTTP %s: %s" % (st, str(body)[:80])))
            continue
        n = normalize(body)
        gb = sorted(json.dumps(x, sort_keys=True, ensure_ascii=False)
                    for x in r["result"]["results"]["bindings"])
        if n["bindings"] == gb:
            ok += 1
            note = "%d rows" % len(gb)
            if n["vars"] != r["vars"]:
                note += "（vars %s→%s，语义列一致）" % (r["vars"], n["vars"])
            rows.append((name, "OK", note))
        else:
            fail += 1
            rows.append((name, "FAIL", "字段级差异（旧 %d rows / 新 %d rows）" % (len(gb), len(n["bindings"]))))

    # B2 负向：原始 NOT EXISTS（未改写）— Ontop 不支持，旧/新栈均 500，应用层改写规避
    ne = [r for r in rules if "NOT EXISTS" in r["select"].upper()]
    for r in ne:
        name = "RAW-NOT-EXISTS/%s/%s" % (r["shape"], r["message"])
        st, body = post(VKG_NEW, raw_query(r["select"]))
        if st == 500 and "Unsupported" in str(body):
            explained += 1
            neg_rows.append((name, "EXPLAINED", "原始 NOT EXISTS 新栈 HTTP 500（Ontop 不支持），应用层改写后 OK"))
        elif st == 200:
            neg_rows.append((name, "INFO", "原始 NOT EXISTS 新栈 HTTP 200（引擎已支持，无碍改写口径）"))
        else:
            fail += 1
            neg_rows.append((name, "FAIL", "新栈 HTTP %s：%s" % (st, str(body)[:80])))
    return ok, explained, fail, rows, neg_rows


def main():
    ok, explained, fail, rows = diff_query_goldens()
    print("=" * 78)
    print("A. 查询语料金标准（23 组）")
    print("-" * 78)
    print("%-30s %-10s %s" % ("组名", "结果", "说明"))
    print("-" * 78)
    for name, status, msg in rows:
        print("%-30s %-10s %s" % (name, status, msg))
    print("查询层差分：OK=%d  EXPLAINED=%d  FAIL=%d  总=%d" % (ok, explained, fail, len(rows)))

    sok, sexp, sfail, srows, neg_rows = diff_shape_selects()
    print("=" * 78)
    print("B. 形状判据 17 段 sh:select（旧栈金标准 → 新栈 Ontop 改写口径）")
    print("-" * 78)
    print("%-48s %-10s %s" % ("形状/消息", "结果", "说明"))
    print("-" * 78)
    for name, status, msg in srows:
        print("%-48s %-10s %s" % (name[:48], status, msg))
    print("-" * 78)
    for name, status, msg in neg_rows:
        print("%-48s %-10s %s" % (name[:48], status, msg))
    print("形状判据差分：OK=%d  EXPLAINED=%d  FAIL=%d  总=%d（正项含定义一致性 1 项）"
          % (sok, sexp, sfail, sok + sexp + sfail))
    print("=" * 78)
    total_fail = fail + sfail
    print("T4-2a 查询层差分合计：FAIL=%d（A %d + B %d）" % (total_fail, fail, sfail))
    return 0 if total_fail == 0 else 2


if __name__ == "__main__":
    raise SystemExit(main())
