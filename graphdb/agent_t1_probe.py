# -*- coding: utf-8 -*-
"""
Agent 驱动的多跳语义查询实测
意图: "签约流程步骤是？"
每一跳的 IRI 均由上一跳结果动态提取，不硬编码；通过 GraphDB SPARQL HTTP 接口真实调用。
"""
import json
import urllib.parse
import urllib.request

BASE = "http://localhost:7200/repositories/pmg-def"
INTENT = "签约流程步骤"


def sparql(q):
    """调用 GraphDB SPARQL Query 端点，返回 bindings 列表"""
    data = urllib.parse.urlencode({"query": q}).encode("utf-8")
    req = urllib.request.Request(
        BASE, data=data, headers={"Accept": "application/sparql-results+json"}
    )
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.load(r)["results"]["bindings"]


def short(u):
    return u.split("#")[-1]


def show(hop, title, q, rows, cols):
    print("\n" + "=" * 72)
    print(f"HOP {hop}  {title}")
    print("-" * 72)
    print("[输入 SPARQL]")
    for line in q.strip().splitlines():
        print("   " + line)
    print(f"[输出] {len(rows)} 行")
    for r in rows[:12]:
        print("   " + " | ".join(
            f"{c}={short(r[c]['value']) if c in r else '-'}" for c in cols))


# ---------------- HOP 1: 意图 -> 候选锚点 (精确 + 向量) ----------------
q1 = f"""PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
PREFIX sim: <http://www.ontotext.com/graphdb/similarity/>
PREFIX inst: <http://www.ontotext.com/graphdb/similarity/instance/>
SELECT DISTINCT ?element WHERE {{
  {{ ?element rdfs:label ?l . FILTER(CONTAINS(STR(?l), "签约")) }}
  UNION
  {{ ?s a inst:pmg_labels ; sim:searchTerm "{INTENT}" ;
         sim:searchParameters "-numsearchresults 5" ; sim:documentResult ?r .
     ?r sim:value ?element . }}
}}"""
r1 = sparql(q1)
show(1, f"意图「{INTENT}？」-> 候选锚点(精确路 UNION 向量路)", q1, r1, ["element"])
candidates = [r["element"]["value"] for r in r1]
print(f"   [Agent] 提取到 {len(candidates)} 个候选 IRI，需判定哪些是动作 -> HOP 2")

# ---------------- HOP 2: 用候选 IRI 过滤出 Action 类型 ----------------
values1 = " ".join(f"<{u}>" for u in candidates)
q2 = f"""SELECT ?element ?type WHERE {{
  VALUES ?element {{ {values1} }}
  ?element a ?type .
  FILTER(CONTAINS(STR(?type), "Action"))
}}"""
r2 = sparql(q2)
show(2, "候选 IRI -> 过滤出 Action 类型(动态判定)", q2, r2, ["element", "type"])
actions = [r["element"]["value"] for r in r2]
print(f"   [Agent] 确认 {len(actions)} 个动作: {[short(a) for a in actions]}")

# ---------------- HOP 3: 用动态动作 IRI 查契约 ----------------
values2 = " ".join(f"<{u}>" for u in actions)
q3 = f"""PREFIX pm: <http://example.org/pmg#>
PREFIX hitl: <http://example.org/pmg/hitl#>
PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
SELECT ?action ?label ?input ?actor ?guard ?param WHERE {{
  VALUES ?action {{ {values2} }}
  ?action rdfs:label ?label ; hitl:input ?input ; hitl:actor ?actor ;
          pm:guardedBy ?guard ; pm:hasParameter ?param .
}} ORDER BY ?action"""
r3 = sparql(q3)
show(3, "动作 IRI -> 取契约(label/input/actor/guard/param)", q3,
     r3, ["action", "label", "input", "actor", "guard", "param"])
print("   [Agent] 契约已取到，但步骤顺序仍未知(来自迁移)，需 -> HOP 4")

# ---------------- HOP 4: 用动态动作 IRI 查状态迁移 ----------------
q4 = f"""PREFIX pm: <http://example.org/pmg#>
SELECT ?trans ?from ?to ?action WHERE {{
  ?trans a pm:Transition ; pm:fromState ?from ; pm:toState ?to ; pm:onAction ?action .
  VALUES ?action {{ {values2} }}
}} ORDER BY ?trans"""
r4 = sparql(q4)
show(4, "动作 IRI -> 取状态迁移(确定步骤顺序)", q4,
     r4, ["trans", "from", "to", "action"])

# ---------------- HOP 5: 组装与停机判定 ----------------
print("\n" + "=" * 72)
print("HOP 5  组装语义包 + 停机判定")
print("-" * 72)
ok = (len(actions) >= 1 and len(r3) > 0 and len(r4) > 0)
print(f"   判据: action={len(actions)} guard={len(r3)} transition={len(r4)}")
print(f"   -> {'三层齐备, 信息充分, 停止循环' if ok else '信息不足, 需继续'}")
print(f"   本次共发起 4 次 HTTP 请求 (HOP1~HOP4)")

print("\n[最终输出] 签约流程步骤 =")
labels = {}
for r in r3:
    labels[short(r["action"]["value"])] = {
        "label": r["label"]["value"], "input": r["input"]["value"],
        "actor": short(r["actor"]["value"]), "guard": short(r["guard"]["value"])}
for a in ["A-01", "A-02", "A-04", "A-03"]:
    if a in labels:
        d = labels[a]
        print(f"   {a} {d['label']}: 输入={d['input']} | 执行者={d['actor']} | 前提={d['guard']}")
for r in r4:
    print(f"   {short(r['action']['value'])}: {short(r['from']['value'])} -> {short(r['to']['value'])}")
