# -*- coding: utf-8 -*-
"""T3 测试 L1：判据层（本体 → 期望判定矩阵）

不打服务、不写库，只从 GraphDB 定义库读 ODRL 判据，算出「期望真值表」，
作为后续 L2 闸门实现的比对基准。

判据来源：pmg-def 仓库（pmg-ontology-v4.ttl）
读法：PERM  = 有 permission
      PROH  = 有 prohibition（优先否决）
      FINAL = PERM and not PROH

用法：
    python graphdb/t3/tests/test_t3_L1_authz.py            # 跑全部断言
    python graphdb/t3/tests/test_t3_L1_authz.py --matrix   # 额外打印 13x3 矩阵
环境变量：
    T3_ENDPOINT  默认 http://localhost:7200/repositories/pmg-def
"""

import json
import os
import sys
import urllib.parse
import urllib.request

ENDPOINT = os.environ.get("T3_ENDPOINT", "http://localhost:7200/repositories/pmg-def")

PREFIX = """PREFIX pm:   <http://example.org/pmg#>
PREFIX odrl: <http://www.w3.org/ns/odrl/2/>
PREFIX hitl: <http://example.org/pmg/hitl#>
PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
"""

# 动力层 13 个动作（A-14..A-17 属查询/报表/邮件，不在本轮范围）
KINETIC = ["A-%02d" % i for i in range(1, 14)]
ROLES = ["role-A", "role-B", "role-C"]
ROLE_LABEL = {"role-A": "项目负责人", "role-B": "管理者", "role-C": "出纳"}

Q_ACTIONS = PREFIX + """SELECT ?aid ?label
 (GROUP_CONCAT(DISTINCT ?permS; separator=",") AS ?perm)
 (GROUP_CONCAT(DISTINCT ?prohS; separator=",") AS ?proh)
 (GROUP_CONCAT(DISTINCT ?dutyS; separator=",") AS ?duty)
 (GROUP_CONCAT(DISTINCT ?actorS; separator=",") AS ?actor)
 (GROUP_CONCAT(DISTINCT ?reqS; separator=",") AS ?req)
 (GROUP_CONCAT(DISTINCT ?parS; separator=",") AS ?par)
 (GROUP_CONCAT(DISTINCT ?grdS; separator=",") AS ?grd)
 (GROUP_CONCAT(DISTINCT ?keyS; separator=",") AS ?key)
WHERE {
  ?a a pm:Action ; rdfs:label ?label ; pm:hasPolicy ?pol .
  BIND(REPLACE(STR(?a), "^.*#", "") AS ?aid)
  FILTER(STRSTARTS(?aid, "A-"))
  OPTIONAL { ?pol odrl:permission  [ odrl:assignee ?p ;  odrl:action ?a ] .
             BIND(REPLACE(STR(?p),  "^.*#", "") AS ?permS) }
  OPTIONAL { ?pol odrl:prohibition [ odrl:assignee ?pr ; odrl:action ?a ] .
             BIND(REPLACE(STR(?pr), "^.*#", "") AS ?prohS) }
  OPTIONAL { ?pol odrl:duty        [ odrl:assignee ?d ;  odrl:action ?dutyA ] .
             BIND(CONCAT(REPLACE(STR(?d), "^.*#", ""), ":", REPLACE(STR(?dutyA), "^.*#", "")) AS ?dutyS) }
  OPTIONAL { ?a hitl:actor ?ac . BIND(REPLACE(STR(?ac), "^.*#", "") AS ?actorS) }
  OPTIONAL { ?a hitl:required ?rq . BIND(STR(?rq) AS ?reqS) }
  OPTIONAL { ?a pm:hasParameter ?pp . BIND(REPLACE(STR(?pp), "^.*#", "") AS ?parS) }
  OPTIONAL { ?a pm:guardedBy ?gg . BIND(REPLACE(STR(?gg), "^.*#", "") AS ?grdS) }
  OPTIONAL { ?a pm:idempotencyKey ?kk . BIND(STR(?kk) AS ?keyS) }
}
GROUP BY ?aid ?label ORDER BY ?aid"""


def sparql(query):
    data = urllib.parse.urlencode({"query": query}).encode("utf-8")
    req = urllib.request.Request(
        ENDPOINT, data=data,
        headers={"Accept": "application/sparql-results+json",
                 "Content-Type": "application/x-www-form-urlencoded"})
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read())["results"]["bindings"]


def split(v):
    return [x for x in (v or "").split(",") if x]


def load():
    acts = {}
    for b in sparql(Q_ACTIONS):
        def g(k):
            return b.get(k, {}).get("value", "")
        aid = g("aid")
        acts[aid] = {
            "id": aid, "label": g("label"),
            "perm": split(g("perm")), "proh": split(g("proh")), "duty": split(g("duty")),
            "actor": split(g("actor")), "req": split(g("req")),
            "params": split(g("par")), "guards": split(g("grd")), "keys": split(g("key")),
        }
    return acts


def decide(act, role, mode="full"):
    """返回 (verdict, reason)。
    mode=full  : PERM and not PROH
    mode=perm  : 只看 PERM（用于对照：省略 prohibition 会不会改变结论）
    """
    if role in act["proh"] and mode == "full":
        return "DENY", "prohibition"
    if role in act["perm"]:
        return "ALLOW", "permission"
    return "DENY", "no_permission"


# ---------------- 断言 ----------------

PASS, FAIL = [], []


def check(name, cond, detail=""):
    (PASS if cond else FAIL).append(name)
    print(("  PASS  " if cond else "  FAIL  ") + name + (("   <- " + detail) if detail and not cond else ""))


def main():
    matrix = "--matrix" in sys.argv
    print("端点:", ENDPOINT)
    acts = load()
    print("动作载入:", len(acts), "个\n")

    # ---- A1 覆盖性：17 个动作全在 ----
    print("[A] 判据完整性")
    check("A1 动作数=17", len(acts) == 17, "实际 %d" % len(acts))
    expect_kinetic = set(KINETIC)
    check("A2 A-01..A-13 齐备", expect_kinetic.issubset(acts.keys()),
          "缺 %s" % (expect_kinetic - set(acts.keys())))

    # ---- A3 每动作恰一个 permission、一个 actor ----
    bad_perm = [k for k, v in acts.items() if len(v["perm"]) != 1 and v["id"] != "A-14"]
    bad_actor = [k for k, v in acts.items() if len(v["actor"]) != 1 and v["id"] != "A-14"]
    check("A3 除 A-14 外恒 1 个 permission", not bad_perm, str(bad_perm))
    check("A4 除 A-14 外恒 1 个 hitl:actor", not bad_actor, str(bad_actor))

    # ---- A5 计数对账（与文档口径一致）----
    print("\n[B] 计数对账")
    n_proh = sum(len(v["proh"]) for v in acts.values())
    n_duty = sum(len(v["duty"]) for v in acts.values())
    n_true = sum(1 for v in acts.values() if "true" in v["req"])
    n_cond = sum(1 for v in acts.values() if "conditional" in v["req"])
    n_false = sum(1 for v in acts.values() if "false" in v["req"])
    self_review = [k for k, v in acts.items() if v["perm"] and v["actor"] and v["perm"] == v["actor"]]
    diff_review = [k for k, v in acts.items() if v["perm"] and v["actor"] and v["perm"] != v["actor"]]
    # 动力层内的自审（A-15/16/17 属报表/邮件，不在本轮）
    self_review_k = [k for k in KINETIC if acts[k]["perm"] and acts[k]["actor"]
                     and acts[k]["perm"] == acts[k]["actor"]]
    print("  prohibition=%d  duty=%d  required: true=%d cond=%d false=%d"
          % (n_proh, n_duty, n_true, n_cond, n_false))
    print("  自审(perm==actor)=%d %s" % (len(self_review), self_review))
    print("  异人(perm!=actor)=%d %s" % (len(diff_review), diff_review))
    check("B1 prohibition 共 6 条", n_proh == 6, "实际 %d" % n_proh)
    check("B2 duty 共 1 条且为 A-03/role-B", acts["A-03"]["duty"] == ["role-B:issueAuthCode"],
          str(acts["A-03"]["duty"]))
    check("B3 required=true 共 13 条", n_true == 13, "实际 %d" % n_true)
    check("B4 required=conditional 共 3 条", n_cond == 3, "实际 %d" % n_cond)
    check("B5 conditional 为 A-02/05/11",
          sorted(k for k, v in acts.items() if "conditional" in v["req"]) == ["A-02", "A-05", "A-11"])
    check("B6 动力层内自审 7 处", len(self_review_k) == 7,
          "实际 %d %s" % (len(self_review_k), self_review_k))
    check("B7 全部动作自审 10 处（含 A-15/16/17 报表邮件）", len(self_review) == 10,
          "实际 %d %s" % (len(self_review), self_review))

    # ---- C 核心：prohibition 在当前数据下是否改变结论 ----
    print("\n[C] prohibition 有效性（关键）")
    redundant, conflict = [], []
    for aid in KINETIC:
        a = acts[aid]
        for role in ROLES:
            full, _ = decide(a, role, "full")
            perm_only, _ = decide(a, role, "perm")
            if full == perm_only:
                if role in a["proh"]:
                    redundant.append((aid, role))
            else:
                conflict.append((aid, role))
    print("  冗余 prohibition（被禁角色本就无许可）：%d 处 %s" % (len(redundant), redundant))
    print("  冲突 prohibition（有许可又被禁）：%d 处 %s" % (len(conflict), conflict))
    check("C1 6 条 prohibition 全部为冗余（无冲突）", len(redundant) == 6 and not conflict,
          "redundant=%d conflict=%s" % (len(redundant), conflict))
    check("C2 当前数据下「仅 permission」与完整判定等价",
          all(decide(acts[a], r, "full")[0] == decide(acts[a], r, "perm")[0]
              for a in KINETIC for r in ROLES))

    # ---- D 真值表 ----
    print("\n[D] 13 动作 × 3 角色 期望判定")
    hdr = "  %-6s %-10s %s" % ("动作", "名称", "  ".join("%-7s" % r for r in ROLES))
    print(hdr)
    print("  " + "-" * (len(hdr) - 2))
    truth = {}
    for aid in KINETIC:
        a = acts[aid]
        cells = []
        for r in ROLES:
            v, why = decide(a, r)
            truth[(aid, r)] = v
            cells.append("%-7s" % ("+" if v == "ALLOW" else "-" + why[:6]))
        print("  %-6s %-10s %s" % (aid, a["label"][:8], "  ".join(cells)))

    if matrix:
        print("\n[E] 明细（角色 → 判定 / 依据）")
        for aid in KINETIC:
            for r in ROLES:
                v, why = decide(acts[aid], r)
                print("  %s %-7s %-6s %s" % (aid, r, v, why))

    # ---- F 期望放行数（供 L2 比对）----
    print("\n[F] 汇总")
    n_allow = sum(1 for v in truth.values() if v == "ALLOW")
    print("  期望 ALLOW 格数 = %d / %d" % (n_allow, len(truth)))
    per_role = {}
    for r in ROLES:
        ids = [a for a in KINETIC if truth[(a, r)] == "ALLOW"]
        per_role[r] = ids
        print("  %-7s %-6s 可执行 %d 个: %s" % (r, ROLE_LABEL[r], len(ids), ",".join(ids)))
    check("F1 期望 ALLOW 共 13 格（每动作恰 1 个执行角色）", n_allow == 13, "实际 %d" % n_allow)
    check("F2 role-A 可执行 7 个", len(per_role["role-A"]) == 7, str(per_role["role-A"]))
    check("F3 role-C 可执行 6 个", len(per_role["role-C"]) == 6, str(per_role["role-C"]))
    # 结构性事实：管理者在动力层零执行权，只担任 hitl:actor（审批）；卡片口径下无参与环节
    check("F4 role-B 动力层执行权=0（仅审批，基线）", len(per_role["role-B"]) == 0,
          "实际 %d %s" % (len(per_role["role-B"]), per_role["role-B"]))

    print("\n结果: %d PASS / %d FAIL" % (len(PASS), len(FAIL)))
    if FAIL:
        print("失败项:", FAIL)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
