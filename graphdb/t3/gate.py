# -*- coding: utf-8 -*-
"""T3 三道闸门（纯函数 + 一次只读取证）

  G1 authorize()     权限检查：permission ∧ ¬prohibition，禁止优先；A-03 另需授权码凭据
  G2 validate()      参数校验：本体参数族 → 必填 / 类型 / 枚举
  G3 precondition()  前置条件：4 类形状模式 → SPARQL 取证 → 判定

本模块不写库、不调外部服务。precondition 通过 ask_fn 注入查询函数，
便于单测替换（默认打 pmg-vkg）。

判据全部来自 Spec（pmg-def），不在代码里硬编码任何业务规则。
"""

import re
import urllib.parse
import urllib.request

# 本体里写成 minCount 0 但人工路径必填的字段（CR-T3-11）。来自 binding.yaml，此处为默认值。
DEFAULT_EXTRA_REQUIRED = {"register": ["amount", "date"],
                           "sign-register": ["amount", "date", "voucherId"],
                           "A-04": ["projectCode"]}

PROJECT_IRI = "http://example.org/pmg#project/%s"
ROLE_NAMES = {"role-A": "项目负责人", "role-B": "管理者", "role-C": "出纳"}


# ---------------- 结果结构 ----------------

def ok(**kw):
    d = {"ok": True, "code": "pass"}
    d.update(kw)
    return d


def deny(code, reason, **kw):
    d = {"ok": False, "code": code, "reason": reason}
    d.update(kw)
    return d


# ---------------- G1 权限检查 ----------------

def authorize(spec, action_id, roles, auth_code_ok=None):
    """纯角色判定。

    roles: 当前操作者拥有的本体角色本地名列表（role-A/role-B/role-C）
    auth_code_ok: 仅 A-03 用；True 表示已持有效授权码，None 表示未提供

    返回 ok(matched=角色) / deny('prohibition'|'no_permission'|'duty_unmet'|'unknown_action')
    """
    a = spec.actions.get(action_id)
    if not a:
        return deny("unknown_action", "动作未在本体声明", http=404)

    allowed_by = None
    blocked_by = []
    for r in roles:
        if r in a["prohibition"]:
            blocked_by.append(r)
            continue          # 该角色被明确禁止，跳过（禁止优先于许可）
        if r in a["permission"]:
            allowed_by = r
            break

    if not allowed_by:
        if blocked_by:
            return deny("prohibition", "角色 %s 被本动作明确禁止" % ",".join(blocked_by),
                        http=403, detail={"prohibition": a["prohibition"]})
        return deny("no_permission", "角色 %s 未获本动作许可" % ",".join(roles or ["<空>"]),
                    http=403, detail={"permission": a["permission"]})

    # duty：需要他人履行的前置义务（当前只有 A-03 的一次性授权码）
    duties = a["duty"]
    if duties and not auth_code_ok:
        return deny("duty_unmet", "本动作需先由 %s 签发一次性授权码" % duties[0].split(":")[0],
                    http=403, detail={"duty": duties})

    return ok(matched=allowed_by, duty=duties)


# ---------------- G2 参数校验 ----------------

def _coerce(spec_type, v):
    """类型容忍：JSON 里数字可能被序列化成字符串。"""
    if spec_type in ("decimal", "double", "float", "integer", "int"):
        try:
            f = float(v)
        except (TypeError, ValueError):
            return None
        return int(f) if spec_type in ("integer", "int") else f
    if spec_type in ("date", "dateTime"):
        s = str(v)
        return s if re.match(r"^\d{4}-\d{2}-\d{2}", s) else None
    return str(v)


def _enum_ok(enum_iris, v):
    """枚举值是本体 IRI local name（stage-sign），API 接受短名 sign 或全名 stage-sign。"""
    s = str(v)
    for e in enum_iris:
        if s == e or s == re.sub(r"^[a-z]+-", "", e):
            return True
    return False


def validate(spec, action_id, params, extra_required=None):
    """返回 ok / deny('param_missing', missing=[...]) / deny('param_invalid', invalid=[...])

    缺字段与值非法区分对待：缺字段可出卡补录，值非法不能出卡（填了错的必须报错）。
    """
    a = spec.actions.get(action_id)
    if not a:
        return deny("unknown_action", "动作未在本体声明", http=404)
    ps = spec.param_set_of(action_id)
    if not ps:
        return deny("param_spec_missing", "动作未声明参数族", http=501)

    pname = a["params"].replace("params-", "")
    # 必填覆盖：先按参数族，再按动作（动作键优先补充，如 A-04 必填 projectCode）
    extra = (set((extra_required or {}).get(pname, []))
             | set((extra_required or {}).get(action_id, [])))

    params = params or {}
    missing, invalid, accepted = [], [], {}

    for f in ps["active"]:
        name = f["name"]
        v = params.get(name)
        required = f["required"] or (name in extra)

        if v is None or v == "" or v == []:
            if required:
                missing.append({"field": name, "desc": f["desc"], "type": f["type"],
                                "enum": f["enum"], "required": True})
            continue

        cv = _coerce(f["type"], v)
        if cv is None:
            invalid.append({"field": name, "value": v,
                            "why": "类型应为 %s" % f["type"]})
            continue
        if f["enum"] and not _enum_ok(f["enum"], cv):
            invalid.append({"field": name, "value": v,
                            "why": "取值应为 %s" % "/".join(
                                re.sub(r"^[a-z]+-", "", e) for e in f["enum"])})
            continue
        accepted[name] = cv

    if invalid:
        return deny("param_invalid", "参数值非法", http=400, invalid=invalid)
    if missing:
        return deny("param_missing", "缺少必填参数", http=200, need_input=True,
                    missing=missing, present=list(accepted), params=accepted)
    ignored = [k for k in params if k not in {f["name"] for f in ps["active"]}]
    return ok(params=accepted, ignored=ignored)


# ---------------- G3 前置条件 ----------------

_NOT_EXISTS = re.compile(
    r"FILTER\s+NOT\s+EXISTS\s*\{((?:[^{}]|\{[^{}]*\})*)\}", re.I)


def rewrite_not_exists(sel):
    """FILTER NOT EXISTS → OPTIONAL + !BOUND。

    Ontop 5.1.0 对 NOT EXISTS 直返 500（T2 已实测），必须改写。
    用哨兵变量，避免依赖 body 里是否出现变量名。
    """
    def rep(m):
        body = m.group(1).strip()
        return "OPTIONAL { %s BIND(1 AS ?__np) } FILTER(!BOUND(?__np))" % body
    return _NOT_EXISTS.sub(rep, sel)


def _shape_query(rule, iri):
    """把一条规则翻成"违反即返回行"的 SPARQL。"""
    kind = rule.get("kind")
    if kind == "sparql":
        sel = rule.get("select", "")
        if not sel:
            return None
        sel = rewrite_not_exists(sel)
        sel = re.sub(r"SELECT\s+\$this\s+WHERE", "SELECT * WHERE", sel, flags=re.I)
        return sel.replace("$this", "<%s>" % iri)

    path = rule.get("path")
    if not path:
        return None
    return "SELECT ?v WHERE { <%s> pm:%s ?v }" % (iri, path)


def precondition(spec, action_id, project_code, ask_fn, strict_unavailable=False):
    """逐形状、逐规则判定。

    ask_fn(sparql) -> list[dict]，返回结果行
    返回 ok / deny('guard_unmet', failures=[...]) / deny('shape_unsupported')
         附 skipped=[...] 表示数据源未就绪、本次未判
    """
    a = spec.actions.get(action_id)
    if not a:
        return deny("unknown_action", "动作未在本体声明", http=404)

    iri = PROJECT_IRI % project_code
    failures, skipped, checked = [], [], []

    for g in a["guards"]:
        sh = spec.shapes.get(g)
        if not sh:
            return deny("shape_unsupported", "形状 %s 未定义" % g, http=501)
        if not sh.get("available", True) and not strict_unavailable:
            skipped.append({"shape": g, "label": sh.get("label"),
                            "why": sh.get("reason", "数据源未就绪")})
            continue

        rules = sh.get("rules", [])
        if not rules or any(r.get("kind") == "unknown" for r in rules):
            return deny("shape_unsupported", "形状 %s 模式无法解释" % g, http=501)

        for rule in rules:
            k = rule.get("kind")
            msg = rule.get("msg") or sh.get("label") or "约束未满足"

            if k == "sparql":
                q = _shape_query(rule, iri)
                if not q:
                    continue
                if ask_fn(q):
                    failures.append({"shape": g, "label": sh.get("label"), "why": msg})
                    break
                continue

            q = _shape_query(rule, iri)
            if not q:
                continue
            rows = ask_fn(q)
            vals = [r.get("v", {}).get("value", "") for r in rows]

            if k == "hasValue":
                names = {re.split(r"[#/]", v)[-1] for v in vals if v}
                if rule.get("hasValue") not in names:
                    failures.append({"shape": g, "label": sh.get("label"), "why": msg,
                                     "expect": rule.get("hasValue"),
                                     "actual": sorted(names)})
                    break
            elif k == "maxCount0":
                if vals:
                    failures.append({"shape": g, "label": sh.get("label"), "why": msg,
                                     "actual": sorted({re.split(r'[#/]', v)[-1] for v in vals if v})})
                    break
            elif k == "minCount1":
                if not vals:
                    failures.append({"shape": g, "label": sh.get("label"), "why": msg,
                                     "actual": "空"})
                    break
                if rule.get("enum"):
                    names = {re.split(r"[#/]", v)[-1] for v in vals if v}
                    if not (names & set(rule["enum"])):
                        failures.append({"shape": g, "label": sh.get("label"), "why": msg,
                                         "actual": sorted(names),
                                         "allowed": rule["enum"]})
                        break
        checked.append(g)

    if failures:
        return deny("guard_unmet", "前置条件未满足", http=409,
                    failures=failures, skipped=skipped, checked=checked)
    return ok(checked=checked, skipped=skipped)


# ---------------- 默认取证函数 ----------------

PREFIX_BLOCK = """PREFIX pm:   <http://example.org/pmg#>
PREFIX sh:   <http://www.w3.org/ns/shacl#>
PREFIX rdf:  <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
"""


def make_ask_fn(endpoint="http://localhost:7200/repositories/pmg-vkg", timeout=20):
    def ask(query):
        if not query:
            return []
        # 形状里的 sh:select 是片段，不带 PREFIX；在此统一注入
        if not query.lstrip().upper().startswith("PREFIX"):
            query = PREFIX_BLOCK + query
        data = urllib.parse.urlencode({"query": query}).encode("utf-8")
        req = urllib.request.Request(
            endpoint, data=data,
            headers={"Accept": "application/sparql-results+json",
                     "Content-Type": "application/x-www-form-urlencoded"})
        with urllib.request.urlopen(req, timeout=timeout) as r:
            import json
            return json.loads(r.read())["results"]["bindings"]
    return ask
