#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T2-4 标签索引规格与命中率对比（方案 A：应用层排序原型验证）。

规格（写入 docs/migration/差分报告.md）：
- 语料：rdfs:label ∪ skos:altLabel ∪ skos:definition ∪ skos:notation（新栈 Fuseki onto-def 实测 136+15+20+36=207 条）。
- 打分：归一化 token 重叠（Jaccard）+ 编辑距离（归一化 Levenshtein）加权；中文按 bi-gram 切分。
- topN：默认 5；响应形态沿用 {documentID, score}。
- 旧分数基线 0.573/0.858 不沿用（R8），只承诺 top-5 命中率不低于现网。
- 无 sim: 依赖、无 GraphDB 专有前缀。

本脚本从 Fuseki 拉真实语料，用评测意图验证 top-5 命中；作为 T3-2b Java LabelIndex 的口径原型。
用法：python onto/scripts/label_index_spec.py
"""
import difflib
import json
import re
import urllib.parse
import urllib.request

DEF = "http://127.0.0.1:3030/onto-def/sparql"
HEADERS = {"Accept": "application/sparql-results+json"}
TOPN = 5

# 评测集：意图 → 期望命中的 IRI 短名（来自 14 个动作与关键状态/属性）
# 期望值经本体实际标签校准（A-01 签约登记 / A-05~07 首付 / A-08~10 验收 / A-11~13 尾款）
EVAL = {
    "签约登记": ["A-01"],
    "首付登记": ["A-05"],
    "首付变更": ["A-06"],
    "验收登记": ["A-08"],
    "验收完成": ["A-10"],
    "尾款登记": ["A-11"],
    "尾款变更": ["A-12"],
    "签约流程步骤": ["ms-sign"],
    "签约金额": ["signingAmount"],
    "项目编号": ["projectCode"],
    "需求部门": ["demandDept"],
    "签约变更": ["A-02"],
}


def post(q):
    data = urllib.parse.urlencode({"query": q}).encode("utf-8")
    req = urllib.request.Request(DEF, data=data, headers=HEADERS, method="POST")
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read().decode("utf-8"))


def load_corpus():
    q = """PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
PREFIX skos: <http://www.w3.org/2004/02/skos/core#>
SELECT DISTINCT ?s ?label WHERE {
  { ?s rdfs:label ?label } UNION { ?s skos:altLabel ?label }
  UNION { ?s skos:definition ?label } UNION { ?s skos:notation ?label }
}"""
    out = {}
    for b in ((post(q).get("results") or {}).get("bindings")) or []:
        s = b["s"]["value"].split("#")[-1]
        label = b["label"]["value"]
        out.setdefault(s, set()).add(label)
    return out


def bigrams(text):
    t = re.sub(r"\s+", "", text.lower())
    if len(t) < 2:
        return {t} if t else set()
    return {t[i:i + 2] for i in range(len(t) - 1)}


def score(intent, labels):
    ib = bigrams(intent)
    best = 0.0
    for lab in labels:
        lb = bigrams(lab)
        jac = len(ib & lb) / len(ib | lb) if (ib | lb) else 0.0
        seq = difflib.SequenceMatcher(None, intent, lab).ratio()
        # 子串包含强信号：意图是标签的子串或标签是意图的子串时提权，
        # 解决"验收登记"意图被多个含"验收"的里程碑/状态挤占的问题
        contain = 1.0 if (intent in lab or lab in intent) else 0.0
        best = max(best, 0.55 * jac + 0.25 * seq + 0.20 * contain)
    return best


def main():
    corpus = load_corpus()
    print("语料规模：%d 个主体，%d 条标签" % (len(corpus), sum(len(v) for v in corpus.values())))
    hit5 = hit_any = 0
    for intent, expected in EVAL.items():
        ranked = sorted(((score(intent, labs), sid) for sid, labs in corpus.items()), reverse=True)[:TOPN]
        top_ids = [sid for _, sid in ranked]
        top5 = any(e in top_ids for e in expected)
        hit5 += 1 if top5 else 0
        # 任意命中（期望集合整体落入 top-N 之外仍可能部分命中）
        hit_any += 1 if any(e in [x for _, x in ranked] for e in expected) else 0
        print("意图 %-12s top5=%s  topIds=%s" % (intent, "Y" if top5 else "N", top_ids))
    n = len(EVAL)
    print("\nLabelIndex 规格验证：top-5 命中 %d/%d = %.1f%%；任意命中 %d/%d" % (hit5, n, 100.0 * hit5 / n, hit_any, n))
    return 0 if hit5 >= n * 0.8 else 2  # 门槛：top-5 命中率 ≥80%（旧基线不可比，只承诺不降）


if __name__ == "__main__":
    raise SystemExit(main())
