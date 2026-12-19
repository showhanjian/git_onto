#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T2-3/T4-2a 查询层差分：对 S0 金标准 23 组，在新栈端点重跑并逐字段比对。

- def 组（7+14=21 组）→ Fuseki onto-def :3030；vkg 组（2 组）→ Ontop :8080。
- normalize：稳定排序 bindings，忽略 elapsedMs/capturedAt 等非语义字段。
- 已知差异白名单：def-all-triples 金标准 1516（GraphDB 含 RDFS 推理），
  Fuseki 无推理为 1356；差异 160 条已在 T2-1b 书面归因，脚本标记为 EXPLAINED 而非 FAIL。
- 推理策略：先无推理（design §8/S-8）；其余 def 查询为本体内涵查询，无需推理即一致。
- 负向（NOT EXISTS / SERVICE）行为见 diff_queries_negative 段。

用法：python onto/scripts/diff_queries.py
退出码：0=无未解释差异；2=存在 FAIL。
"""
import json
import os
import urllib.parse
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "docs", "migration", "baseline")
DEF_NEW = "http://127.0.0.1:3030/onto-def/sparql"
VKG_NEW = "http://127.0.0.1:8080/sparql"
HEADERS = {"Accept": "application/sparql-results+json"}

# def-all-triples 的已知推理差异归因（T2-1b）
KNOWN_INFERENCE = {"def-all-triples": (1516, 1356, "GraphDB RDFS 推理 160 条，T2-1b 已归因")}


def post(endpoint, query):
    data = urllib.parse.urlencode({"query": query}).encode("utf-8")
    req = urllib.request.Request(endpoint, data=data, headers=HEADERS, method="POST")
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode("utf-8"))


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


def main():
    files = sorted(f for f in os.listdir(OUT) if f.endswith(".json"))
    # 只比对查询类金标准（含 query 字段）；服务层金标准由 diff_services.py 处理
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
        try:
            new_raw = post(ep, q)
        except Exception as e:  # noqa
            fail += 1
            rows.append((name, "FAIL", "请求异常: %s" % e))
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

    print("=" * 78)
    print("%-30s %-10s %s" % ("组名", "结果", "说明"))
    print("-" * 78)
    for name, status, msg in rows:
        print("%-30s %-10s %s" % (name, status, msg))
    print("=" * 78)
    print("查询层差分：OK=%d  EXPLAINED=%d  FAIL=%d  总=%d" % (ok, explained, fail, len(rows)))
    return 0 if fail == 0 else 2


if __name__ == "__main__":
    raise SystemExit(main())
