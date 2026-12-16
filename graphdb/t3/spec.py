# -*- coding: utf-8 -*-
"""T3 本体规格加载器

把 GraphDB 定义库（pmg-def）里的三份声明读成内存结构，供闸门使用：
  - 17 个 pm:Action  → 权限矩阵 / hitl / 参数族 / 前置形状 / 幂等键
  - 7 个 pm:ParameterSet → 字段规格（required / type / enum / order）
  - 22 个 sh:NodeShape → 4 类判定模式 + sparql 约束

设计要点：
  1. 只读、不缓存磁盘；每请求从 pmg-def 实时加载一次（判据始终跟随本体），
     定义库查询合并为单条 UNION，实例库探测合并为单条 VALUES 批量查询。
  2. 认不出模式的形状不静默跳过，标 kind='unknown'，运行时返 501。
  3. 形状依赖的谓词在实例库无数据时标 unavailable，运行时返 SKIP（不是 fail）。
  4. 字段废弃状态读本体 pm:deprecated，不再硬编码排除列表——本体是唯一定义源。

用法：
    python graphdb/t3/spec.py            # 打印规格摘要
    from spec import Spec; s = Spec.load()
"""

import json
import os
import re
import sys
import urllib.parse
import urllib.request

DEF_ENDPOINT = os.environ.get("T3_DEF", "http://localhost:7200/repositories/pmg-def")
VKG_ENDPOINT = os.environ.get("T3_VKG", "http://localhost:7200/repositories/pmg-vkg")

PREFIX = """PREFIX pm:   <http://example.org/pmg#>
PREFIX odrl: <http://www.w3.org/ns/odrl/2/>
PREFIX hitl: <http://example.org/pmg/hitl#>
PREFIX sh:   <http://www.w3.org/ns/shacl#>
PREFIX rdf:  <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
"""

# 动力层动作（A-14 起为查询/报表/邮件）
KINETIC_PREFIX = "A-"
STAGE_MAP = {"stage-sign": "sign", "stage-first": "first",
             "stage-accept": "accept", "stage-final": "final"}

# 字段废弃状态从本体 pm:deprecated 读取（见 Q_FIELDS），不再硬编码。
# 历史：approver 曾靠本文件硬编码排除；现已在 pmg-ontology-v4.ttl 标记为 pm:deprecated true。


def _post(endpoint, query, timeout=30):
    data = urllib.parse.urlencode({"query": query}).encode("utf-8")
    req = urllib.request.Request(
        endpoint, data=data,
        headers={"Accept": "application/sparql-results+json",
                 "Content-Type": "application/x-www-form-urlencoded"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read())["results"]["bindings"]


def _local(iri):
    return re.split(r"[#/]", iri)[-1] if iri else ""


def _val(b, k):
    return b.get(k, {}).get("value", "")


def _split(v):
    return [x for x in (v or "").split(",") if x]


def _split_pipe(v):
    seen, out = set(), []
    for x in (v or "").split("|"):
        x = x.strip()
        if x and x not in seen:
            seen.add(x)
            out.append(x)
    return out


# 四条判据查询合并为一条 UNION（每请求仅 1 次定义库读）。
# 各分支用投影常量 ?kind 标记类型，Python 侧按 kind 分流回原有内存结构。
# 字段分支新增 ?dep 读本体 pm:deprecated，废弃状态不再硬编码。
Q_DEF = PREFIX + """SELECT * WHERE {
  {
    SELECT ("action" AS ?kind) ?aid ?label
     (GROUP_CONCAT(DISTINCT ?permS; separator=",") AS ?perm)
     (GROUP_CONCAT(DISTINCT ?prohS; separator=",") AS ?proh)
     (GROUP_CONCAT(DISTINCT ?dutyS; separator=",") AS ?duty)
     (GROUP_CONCAT(DISTINCT ?actorS; separator=",") AS ?actor)
     (GROUP_CONCAT(DISTINCT ?reqS; separator=",") AS ?req)
     (GROUP_CONCAT(DISTINCT ?parS; separator=",") AS ?par)
     (GROUP_CONCAT(DISTINCT ?grdS; separator=",") AS ?grd)
     (GROUP_CONCAT(DISTINCT ?keyS; separator=",") AS ?key)
     (GROUP_CONCAT(DISTINCT ?appS; separator=",") AS ?applies)
    WHERE {
      ?a a ?cls ; rdfs:label ?label ; pm:hasPolicy ?pol .
      FILTER(?cls = pm:Action)
      BIND(REPLACE(STR(?a), "^.*#", "") AS ?aid)
      OPTIONAL { ?pol odrl:permission  [ odrl:assignee ?p ;  odrl:action ?a ] . BIND(REPLACE(STR(?p),  "^.*#", "") AS ?permS) }
      OPTIONAL { ?pol odrl:prohibition [ odrl:assignee ?pr ; odrl:action ?a ] . BIND(REPLACE(STR(?pr), "^.*#", "") AS ?prohS) }
      OPTIONAL { ?pol odrl:duty        [ odrl:assignee ?d ;  odrl:action ?da ] . BIND(CONCAT(REPLACE(STR(?d),"^.*#",""),":",REPLACE(STR(?da),"^.*#","")) AS ?dutyS) }
      OPTIONAL { ?a hitl:actor ?ac . BIND(REPLACE(STR(?ac), "^.*#", "") AS ?actorS) }
      OPTIONAL { ?a hitl:required ?rq . BIND(STR(?rq) AS ?reqS) }
      OPTIONAL { ?a pm:hasParameter ?pp . BIND(REPLACE(STR(?pp), "^.*#", "") AS ?parS) }
      OPTIONAL { ?a pm:guardedBy ?gg . BIND(REPLACE(STR(?gg), "^.*#", "") AS ?grdS) }
      OPTIONAL { ?a pm:idempotencyKey ?kk . BIND(STR(?kk) AS ?keyS) }
      OPTIONAL { ?a pm:appliesTo ?ap . BIND(REPLACE(STR(?ap), "^.*#", "") AS ?appS) }
    }
    GROUP BY ?aid ?label
  }
  UNION
  {
    SELECT ("param" AS ?kind) ?setLabel ?pname ?dt ?minC ?maxC ?order ?desc ?dep
     (GROUP_CONCAT(DISTINCT ?enumV; separator="|") AS ?enum)
    WHERE {
      ?set a pm:ParameterSet ; rdfs:label ?setLabel ; sh:property ?f .
      ?f sh:path ?path ; sh:order ?order .
      BIND(REPLACE(STR(?path), "^.*#param-", "") AS ?pname)
      OPTIONAL { ?f sh:datatype ?d . BIND(REPLACE(STR(?d), "^.*#", "") AS ?dt) }
      OPTIONAL { ?f sh:minCount ?minC }
      OPTIONAL { ?f sh:maxCount ?maxC }
      OPTIONAL { ?f sh:description ?desc }
      OPTIONAL { ?f pm:deprecated ?dp . BIND(STR(?dp) AS ?dep) }
      OPTIONAL { ?f sh:in ?list . ?list rdf:rest*/rdf:first ?ev . BIND(REPLACE(STR(?ev), "^.*#", "") AS ?enumV) }
    }
    GROUP BY ?setLabel ?pname ?dt ?minC ?maxC ?order ?desc ?dep
  }
  UNION
  {
    SELECT ("shape_prop" AS ?kind) ?shape ?slabel ?msg ?path ?hasValue ?minC ?maxCount
     (GROUP_CONCAT(DISTINCT ?enumV; separator="|") AS ?enum)
    WHERE {
      ?shape a sh:NodeShape ; sh:property ?ps .
      ?ps sh:path ?path .
      OPTIONAL { ?shape rdfs:label ?slabel }
      OPTIONAL { ?ps sh:message ?msg }
      OPTIONAL { ?ps sh:hasValue ?hv . BIND(REPLACE(STR(?hv), "^.*#", "") AS ?hasValue) }
      OPTIONAL { ?ps sh:minCount ?minC }
      OPTIONAL { ?ps sh:maxCount ?maxCount }
      OPTIONAL { ?ps sh:in ?l . ?l rdf:rest*/rdf:first ?ev . BIND(REPLACE(STR(?ev), "^.*#", "") AS ?enumV) }
    }
    GROUP BY ?shape ?slabel ?msg ?path ?hasValue ?minC ?maxCount
  }
  UNION
  {
    SELECT ("shape_sparql" AS ?kind) ?shape ?slabel ?msg ?sel
    WHERE {
      ?shape a sh:NodeShape ; sh:sparql ?sp .
      ?sp sh:select ?sel .
      OPTIONAL { ?shape rdfs:label ?slabel }
      OPTIONAL { ?sp sh:message ?msg }
    }
  }
}"""

# 保留四条原查询常量仅为兼容引用（如外部探针），判据加载统一走 Q_DEF。
Q_ACTIONS = PREFIX + """SELECT ?aid ?label ?cls
 (GROUP_CONCAT(DISTINCT ?permS; separator=",") AS ?perm)
 (GROUP_CONCAT(DISTINCT ?prohS; separator=",") AS ?proh)
 (GROUP_CONCAT(DISTINCT ?dutyS; separator=",") AS ?duty)
 (GROUP_CONCAT(DISTINCT ?actorS; separator=",") AS ?actor)
 (GROUP_CONCAT(DISTINCT ?reqS; separator=",") AS ?req)
 (GROUP_CONCAT(DISTINCT ?parS; separator=",") AS ?par)
 (GROUP_CONCAT(DISTINCT ?grdS; separator=",") AS ?grd)
 (GROUP_CONCAT(DISTINCT ?keyS; separator=",") AS ?key)
 (GROUP_CONCAT(DISTINCT ?appS; separator=",") AS ?applies)
WHERE {
  ?a a ?cls ; rdfs:label ?label ; pm:hasPolicy ?pol .
  FILTER(?cls = pm:Action)
  BIND(REPLACE(STR(?a), "^.*#", "") AS ?aid)
  OPTIONAL { ?pol odrl:permission  [ odrl:assignee ?p ;  odrl:action ?a ] .
             BIND(REPLACE(STR(?p),  "^.*#", "") AS ?permS) }
  OPTIONAL { ?pol odrl:prohibition [ odrl:assignee ?pr ; odrl:action ?a ] .
             BIND(REPLACE(STR(?pr), "^.*#", "") AS ?prohS) }
  OPTIONAL { ?pol odrl:duty        [ odrl:assignee ?d ;  odrl:action ?da ] .
             BIND(CONCAT(REPLACE(STR(?d),"^.*#",""),":",REPLACE(STR(?da),"^.*#","")) AS ?dutyS) }
  OPTIONAL { ?a hitl:actor ?ac . BIND(REPLACE(STR(?ac), "^.*#", "") AS ?actorS) }
  OPTIONAL { ?a hitl:required ?rq . BIND(STR(?rq) AS ?reqS) }
  OPTIONAL { ?a pm:hasParameter ?pp . BIND(REPLACE(STR(?pp), "^.*#", "") AS ?parS) }
  OPTIONAL { ?a pm:guardedBy ?gg . BIND(REPLACE(STR(?gg), "^.*#", "") AS ?grdS) }
  OPTIONAL { ?a pm:idempotencyKey ?kk . BIND(STR(?kk) AS ?keyS) }
  OPTIONAL { ?a pm:appliesTo ?ap . BIND(REPLACE(STR(?ap), "^.*#", "") AS ?appS) }
}
GROUP BY ?aid ?label ?cls ORDER BY ?aid"""

Q_PARAMS = PREFIX + """SELECT ?setLabel ?pname ?dt ?minC ?maxC ?order ?desc
 (GROUP_CONCAT(DISTINCT ?enumV; separator="|") AS ?enum)
WHERE {
  ?set a pm:ParameterSet ; rdfs:label ?setLabel ; sh:property ?f .
  ?f sh:path ?path ; sh:order ?order .
  BIND(REPLACE(STR(?path), "^.*#param-", "") AS ?pname)
  OPTIONAL { ?f sh:datatype ?d . BIND(REPLACE(STR(?d), "^.*#", "") AS ?dt) }
  OPTIONAL { ?f sh:minCount ?minC }
  OPTIONAL { ?f sh:maxCount ?maxC }
  OPTIONAL { ?f sh:description ?desc }
  OPTIONAL { ?f sh:in ?list . ?list rdf:rest*/rdf:first ?ev .
             BIND(REPLACE(STR(?ev), "^.*#", "") AS ?enumV) }
}
GROUP BY ?setLabel ?pname ?dt ?minC ?maxC ?order ?desc ORDER BY ?setLabel ?order"""

Q_SHAPE_PROP = PREFIX + """SELECT ?shape ?slabel ?msg ?path ?hasValue ?minC ?maxCount
 (GROUP_CONCAT(DISTINCT ?enumV; separator="|") AS ?enum)
WHERE {
  ?shape a sh:NodeShape ; sh:property ?ps .
  ?ps sh:path ?path .
  OPTIONAL { ?shape rdfs:label ?slabel }
  OPTIONAL { ?ps sh:message ?msg }
  OPTIONAL { ?ps sh:hasValue ?hv . BIND(REPLACE(STR(?hv), "^.*#", "") AS ?hasValue) }
  OPTIONAL { ?ps sh:minCount ?minC }
  OPTIONAL { ?ps sh:maxCount ?maxCount }
  OPTIONAL { ?ps sh:in ?l . ?l rdf:rest*/rdf:first ?ev .
             BIND(REPLACE(STR(?ev), "^.*#", "") AS ?enumV) }
}
GROUP BY ?shape ?slabel ?msg ?path ?hasValue ?minC ?maxCount ORDER BY ?shape"""

Q_SHAPE_SPARQL = PREFIX + """SELECT ?shape ?slabel ?msg ?sel WHERE {
  ?shape a sh:NodeShape ; sh:sparql ?sp .
  ?sp sh:select ?sel .
  OPTIONAL { ?shape rdfs:label ?slabel }
  OPTIONAL { ?sp sh:message ?msg }
} ORDER BY ?shape ?msg"""


class Spec(object):
    def __init__(self):
        self.actions = {}       # aid -> dict
        self.param_sets = {}    # setLabel -> {'name','fields':[...]}
        self.shapes = {}        # shape -> dict
        self.set_by_field_prefix = {}  # params-xxx -> setLabel

    # ---------- 加载 ----------
    @classmethod
    def load(cls):
        """每请求实时加载：1 次定义库读（Q_DEF）+ 1 次实例库批量探测（VALUES）。"""
        s = cls()
        rows = _post(DEF_ENDPOINT, Q_DEF)
        s._load_actions(rows)
        s._load_params(rows)
        s._load_shapes(rows)
        s._probe_shapes()
        return s

    @staticmethod
    def _of(rows, kind):
        return [b for b in rows if _val(b, "kind") == kind]

    def _load_actions(self, rows):
        for b in self._of(rows, "action"):
            aid = _val(b, "aid")
            if not aid.startswith(KINETIC_PREFIX) and aid != "A-14":
                pass
            self.actions[aid] = {
                "id": aid,
                "label": _val(b, "label"),
                "permission": _split(_val(b, "perm")),
                "prohibition": _split(_val(b, "proh")),
                "duty": _split(_val(b, "duty")),
                "hitl_actor": _split(_val(b, "actor")),
                "hitl_required": (_split(_val(b, "req")) or ["false"])[0],
                "params": (_split(_val(b, "par")) or [""])[0],
                "guards": _split(_val(b, "grd")),
                "idem_key": (_split(_val(b, "key")) or [""])[0],
                "applies_to": _split(_val(b, "applies")),
            }

    def _load_params(self, rows):
        raw = {}
        for b in self._of(rows, "param"):
            set_label = _val(b, "setLabel")
            pname = _val(b, "pname")
            rec = {
                "name": pname,
                "field": "pm:param-" + pname,
                "type": _val(b, "dt") or "string",
                "required": int(_val(b, "minC") or 0) >= 1,
                "max_count": int(_val(b, "maxC") or 1) if _val(b, "maxC") else 1,
                "order": int(_val(b, "order") or 99),
                "desc": _val(b, "desc"),
                "enum": _split_pipe(_val(b, "enum")),
                "deprecated": _val(b, "dep").lower() == "true",
            }
            raw.setdefault(set_label, {})[pname] = rec
        for set_label, fields in raw.items():
            ordered = sorted(fields.values(), key=lambda x: x["order"])
            name = self._set_name(set_label)
            self.param_sets[name] = {
                "label": set_label,
                "fields": ordered,
                "active": [f for f in ordered if not f["deprecated"]],
                "deprecated": [f["name"] for f in ordered if f["deprecated"]],
            }
            self.set_by_field_prefix[name] = set_label

    @staticmethod
    def _set_name(label):
        m = {"签约登记族参数": "sign-register",
             "登记族参数": "register", "变更族参数": "change", "完成族参数": "complete",
             "作废族参数": "void", "查询族参数": "query", "报表族参数": "report",
             "邮件族参数": "email"}
        return m.get(label, label)

    def _load_shapes(self, rows):
        for b in self._of(rows, "shape_prop"):
            name = _local(_val(b, "shape"))
            sh = self.shapes.setdefault(name, {
                "name": name, "label": _val(b, "slabel"), "kind": None,
                "rules": [], "deps": [], "available": True, "reason": ""})
            path = _local(_val(b, "path"))
            hv = _val(b, "hasValue")
            mn, mx = _val(b, "minC"), _val(b, "maxCount")
            if hv:
                kind = "hasValue"
            elif mx == "0":
                kind = "maxCount0"
            elif mn and int(mn) >= 1:
                kind = "minCount1"
            else:
                kind = "unknown"
            sh["kind"] = sh["kind"] or kind
            sh["rules"].append({"kind": kind, "path": path, "hasValue": hv,
                                "minCount": int(mn or 0), "maxCount": int(mx) if mx else None,
                                "enum": _split_pipe(_val(b, "enum")), "msg": _val(b, "msg")})

        for b in self._of(rows, "shape_sparql"):
            name = _local(_val(b, "shape"))
            sel = _val(b, "sel")
            sh = self.shapes.setdefault(name, {
                "name": name, "label": _val(b, "slabel"), "kind": "sparql",
                "rules": [], "deps": [], "available": True, "reason": ""})
            if sh["kind"] not in ("sparql",):
                sh["kind"] = "sparql"
            sh["rules"].append({"kind": "sparql", "select": sel, "msg": _val(b, "msg")})

    def _probe_shapes(self):
        """检测 sparql 形状依赖的关系谓词在实例库有没有数据（实时、批量）。

        与旧版逐谓词查询不同：把所有依赖谓词放进一条 VALUES 查询一次问出存在性，
        VKG 库读从「形状数 × 谓词数」降为固定 1 次。COUNT=0 的谓词对应的形状
        标 available=False，运行时返 SKIP（不是 fail），避免把"数据源未接"
        误判成"业务条件不满足"。
        """
        deps_of = {}
        all_preds = set()
        for name, sh in self.shapes.items():
            if sh["kind"] != "sparql":
                continue
            preds = set(re.findall(r"pm:([A-Za-z][A-Za-z0-9_]*)",
                                   " ".join(r.get("select", "") for r in sh["rules"] if r.get("kind") == "sparql")))
            # 去掉被 $this 直接引用的数据属性（signingState 等），只留关系谓词
            rel = sorted(p for p in preds if p.startswith("project") or p == "voucherType")
            sh["deps"] = rel
            deps_of[name] = rel
            all_preds.update(rel)
        if not all_preds:
            return
        values = " ".join("pm:%s" % p for p in sorted(all_preds))
        q = PREFIX + ("SELECT ?p (COUNT(?s) AS ?n) WHERE { VALUES ?p { %s } ?s ?p ?o } "
                      "GROUP BY ?p" % values)
        try:
            rows = _post(VKG_ENDPOINT, q, timeout=20)
            present = {_local(_val(b, "p")): int(_val(b, "n") or 0) for b in rows}
        except Exception:
            present = {}  # 实例库不可达 → 全部视为未就绪（SKIP 降级，不误判业务违规）
        for name, rel in deps_of.items():
            unbound = [p for p in rel if present.get(p, 0) == 0]
            if unbound:
                self.shapes[name]["available"] = False
                self.shapes[name]["reason"] = "实例库无 %s 数据（mapping 未覆盖）" % ",".join(unbound)

    # ---------- 派生 ----------
    def kinetic_actions(self):
        """动力层 = A-01..A-13。A-14 查询 / A-15~17 报表邮件不在本轮。"""
        out = []
        for a in sorted(self.actions):
            m = re.match(r"^A-(\d\d)$", a)
            if m and 1 <= int(m.group(1)) <= 13:
                out.append(a)
        return out

    def decision_table(self):
        """39 格：permission ∧ ¬prohibition"""
        out = {}
        for aid in self.kinetic_actions():
            a = self.actions[aid]
            for role in ("role-A", "role-B", "role-C"):
                if role in a["prohibition"]:
                    out[(aid, role)] = ("DENY", "prohibition")
                elif role in a["permission"]:
                    out[(aid, role)] = ("ALLOW", "permission")
                else:
                    out[(aid, role)] = ("DENY", "no_permission")
        return out

    def param_set_of(self, aid):
        name = self.actions.get(aid, {}).get("params", "").replace("params-", "")
        return self.param_sets.get(name)


def main():
    s = Spec.load()
    print("动作 %d 个，参数族 %d 个，形状 %d 个\n" % (
        len(s.actions), len(s.param_sets), len(s.shapes)))

    print("=== 参数族（动力层 4 族）===")
    for name in ("register", "change", "complete", "void"):
        ps = s.param_sets.get(name)
        if not ps:
            continue
        req = [f["name"] for f in ps["active"] if f["required"]]
        opt = [f["name"] for f in ps["active"] if not f["required"]]
        enums = {f["name"]: f["enum"] for f in ps["active"] if f["enum"]}
        print("[%s] %s" % (name, ps["label"]))
        print("  必填:", ",".join(req))
        print("  可选:", ",".join(opt))
        if enums:
            print("  枚举:", enums)
        if ps["deprecated"]:
            print("  已废弃(不参与卡片):", ps["deprecated"])

    print("\n=== 形状模式分布 ===")
    from collections import Counter
    print(dict(Counter(sh["kind"] for sh in s.shapes.values())))
    print("\n=== 数据源未就绪的形状 ===")
    bad = [(n, sh["reason"]) for n, sh in s.shapes.items() if not sh["available"]]
    for n, r in sorted(bad):
        print("  %-36s %s" % (n, r))
    if not bad:
        print("  （无）")

    print("\n=== 被动力层引用的形状总数 ===")
    used = set()
    for aid in s.kinetic_actions():
        used.update(s.actions[aid]["guards"])
    print("%d 个：%s" % (len(used), ",".join(sorted(used))))
    return 0


if __name__ == "__main__":
    sys.exit(main())
