# -*- coding: utf-8 -*-
"""T3 受控行动：Action_Control

    POST /pmg/kinetic/v1/actions/{actionId}         首发：判权 → 校参 → （缺则出卡 / 需确认则出卡）→ 前置 → 转发
    POST /pmg/kinetic/v1/actions/{actionId}/card    回填：校验卡 → 合并 → 重跑校参与前置 → 转发
    POST /pmg/kinetic/v1/actions/{actionId}/card/cancel  取消：仅卡片归属人可撤，写 card_cancelled
    POST /pmg/kinetic/v1/authcodes                  A-03 的 duty：由 role-B 签发一次性授权码
    GET  /pmg/kinetic/v1/actions                    能力目录：13 个动作的中文名 / 角色 / 参数族 / 字段
    GET  /pmg/kinetic/v1/cards?operator=&state=     开放卡列表（state=open|consumed|cancelled|expired|all）
    GET  /pmg/kinetic/v1/cards/{cardId}             单卡视图（供宿主重渲染）
    GET  /health, GET /log/{cardId}                 观测

一次请求的完整链路：
    令牌 → G1 权限检查 → G2 参数校验 → 卡片（缺字段/需确认）→ G3 前置条件 → binding 转发 → 日志

本模块只编排，判定规则全部委托 gate.py，判据全部来自本体（spec.py）。
所有交互痕迹只写 t_action_log（append-only），卡片状态全部由事件推导：
有 card_issue、无 card_consumed / card_cancelled 且未过期 = open。
宿主协同面（目录 / 列表 / 单卡 / 取消）与业务面同一份判据，无第二套状态。
"""

import hashlib
import json
import os
import re
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from datetime import datetime, timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(os.path.dirname(HERE), "common"))

import gate                       # noqa: E402
import identity                   # noqa: E402
import spec as spec_mod           # noqa: E402

DB_ARGS = ["docker", "exec", "-i", "pmg-mysql", "mariadb", "-uroot", "-ppmg123",
           "-D", "pmg", "-N", "-B"]
SQL_LOCK = threading.Lock()
CARD_TTL_SEC = 15 * 60
PORT = int(os.environ.get("T3_PORT", "7303"))

SPEC = None
BINDING = None


class SqlError(Exception):
    def __init__(self, stderr):
        self.stderr = stderr
        m = re.search(r"ERROR (\d+)", stderr or "")
        self.errno = int(m.group(1)) if m else None
        super().__init__((stderr or "").strip()[:300])


class SpecUnavailable(Exception):
    """判据加载失败：定义库/实例库不可达，请求须 fail-closed（503）。"""


def boot():
    """启动只加载 binding 路由；判据不在此处固化，改为每请求实时读本体。"""
    global BINDING
    with open(os.path.join(HERE, "binding.json"), encoding="utf-8") as f:
        BINDING = json.load(f)


def refresh_spec():
    """每请求实时加载判据。

    判据来源 = GraphDB 定义库（Q_DEF 单条 UNION）+ 实例库批量探测（VALUES），
    共 2 次库读。失败抛 SpecUnavailable，由请求入口转 503 dependency_unavailable。
    ThreadingHTTPServer 下每次 load 产出独立 Spec 实例，不共享可变状态。
    """
    global SPEC
    try:
        SPEC = spec_mod.Spec.load()
    except Exception as e:
        raise SpecUnavailable(str(e)[:200])


def sql(stmt, rows=False):
    with SQL_LOCK:
        p = subprocess.run(DB_ARGS, input=stmt, capture_output=True, text=True, encoding="utf-8")
    if p.returncode != 0:
        raise SqlError(p.stderr)
    out = (p.stdout or "").strip()
    if not rows:
        return out
    return [line.split("\t") for line in out.split("\n") if line]


def _q(v):
    if v is None:
        return "NULL"
    s = str(v).replace("\\", "\\\\").replace("'", "''")
    return "'%s'" % s


def _sha(obj):
    return hashlib.sha256(json.dumps(obj, sort_keys=True, ensure_ascii=False)
                          .encode("utf-8")).hexdigest()


# ---------------- 日志（唯一写入口） ----------------

def log(trace, card_id, actor, action_id, project, event, outcome, payload):
    """project = 内部序号（t_project.id 的字符串形式）；A-01 建档前出卡为 NULL。"""
    pj = json.dumps(payload or {}, ensure_ascii=False)
    # project_id 是 BIGINT：只有内部序号（纯数字）才落列；非法值由调用方写入 payload
    pid = _q(project) if (project not in (None, "") and str(project).isdigit()) else "NULL"
    stmt = ("INSERT INTO t_action_log (trace_id,card_id,actor,action_id,project_id,"
            "event_type,outcome,payload,payload_sha) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s);"
            % (_q(trace), _q(card_id), _q(actor), _q(action_id), pid,
               _q(event), _q(outcome), _q(pj), _q(_sha(payload or {}))))
    sql(stmt)


def log_try(trace, card_id, actor, action_id, project, event, outcome, payload):
    """返回 True 表示写入成功；False 表示被唯一约束挡下（同卡同类事件已存在）。"""
    try:
        log(trace, card_id, actor, action_id, project, event, outcome, payload)
        return True
    except SqlError as e:
        if e.errno == 1062:
            return False
        raise


# ---------------- 卡片（状态由事件推导） ----------------

def card_open(trace, actor, action_id, project, mode, missing, present_map):
    card_id = "C" + uuid.uuid4().hex[:25]
    expires = (datetime.now() + timedelta(seconds=CARD_TTL_SEC)).strftime("%Y-%m-%d %H:%M:%S")
    log(trace, card_id, actor, action_id, project, "card_issue", "pending",
        {"mode": mode, "missing": missing, "present": list(present_map or {}),
         "present_map": present_map or {},
         "expires_at": expires, "ttl": CARD_TTL_SEC})
    return card_id, expires


def card_info(card_id):
    rows = sql("SELECT payload, ts, action_id, project_id, actor FROM t_action_log "
               "WHERE card_id=%s AND event_type='card_issue' LIMIT 1;" % _q(card_id), rows=True)
    if not rows:
        return None
    pl = json.loads(rows[0][0]) if rows[0][0] and rows[0][0] != "NULL" else {}
    proj = rows[0][3]
    return {"payload": pl, "ts": rows[0][1], "action_id": rows[0][2],
            "project": "" if proj in ("NULL", None) else proj, "actor": rows[0][4]}


def card_state(card_id):
    """open / consumed / cancelled —— 全由事件推导，不读状态字段。"""
    rows = sql("SELECT event_type FROM t_action_log WHERE card_id=%s "
               "AND event_type IN ('card_issue','card_consumed','card_cancelled');" % _q(card_id),
               rows=True)
    types = {r[0] for r in rows}
    if "card_consumed" in types:
        return "consumed"
    if "card_cancelled" in types:
        return "cancelled"
    if "card_issue" in types:
        return "open"
    return "missing"


def _marks(raw):
    if not raw or raw == "NULL":
        return set()
    return {x for x in str(raw).split(",") if x}


def _view(card_id, actor, action_id, project, payload, marks):
    """卡片视图：渲染所需的一切都在这里，宿主不需要再查本体或日志。"""
    now = datetime.now()
    exp = (payload or {}).get("expires_at")
    try:
        exp_dt = datetime.strptime(exp, "%Y-%m-%d %H:%M:%S") if exp else None
    except ValueError:
        exp_dt = None
    if "card_consumed" in marks:
        state = "consumed"
    elif "card_cancelled" in marks:
        state = "cancelled"
    elif exp_dt and exp_dt < now:
        state = "expired"
    else:
        state = "open"
    mode = (payload or {}).get("mode", "fill")
    present_map = (payload or {}).get("present_map") or {}
    spec = SPEC.actions.get(action_id) or {}
    view = {
        "status": "need_input" if state == "open" else "closed",
        "cardId": card_id,
        "state": state,
        "actionId": action_id,
        "title": spec.get("label") or action_id,
        "project": project,
        "actor": actor,
        "mode": mode,
        "expiresAt": exp,
        "ttlRemaining": max(0, int((exp_dt - now).total_seconds())) if exp_dt else None,
        "missing": (payload or {}).get("missing") or [],
        "present": (payload or {}).get("present") or [],
        "fields": _field_spec(action_id, present_map),
        "actions": [{"id": "submit", "label": "提交"}, {"id": "cancel", "label": "取消"}],
    }
    if mode == "confirm":
        view["confirm"] = {"actionId": action_id, "project": project, "params": present_map}
    return view


def card_view(card_id):
    info = card_info(card_id)
    if not info:
        return None
    rows = sql("SELECT GROUP_CONCAT(DISTINCT event_type) FROM t_action_log "
               "WHERE card_id=%s AND event_type IN ('card_consumed','card_cancelled');"
               % _q(card_id), rows=True)
    marks = _marks(rows[0][0]) if rows else set()
    return _view(card_id, info["actor"], info["action_id"], info["project"],
                 info["payload"], marks)


def list_cards(operator, state="open", limit=20):
    """开放卡列表：一次查询取全部 issue + 生命周期标记，不逐卡回查。"""
    actor = _actor_id(operator) if operator else None
    where = "i.event_type='card_issue' AND i.card_id IS NOT NULL"
    if actor:
        where += " AND i.actor=%s" % _q(actor)
    rows = sql("SELECT i.card_id, i.actor, i.action_id, i.project_id, i.payload, "
               "(SELECT GROUP_CONCAT(DISTINCT c.event_type) FROM t_action_log c "
               " WHERE c.card_id=i.card_id "
               "   AND c.event_type IN ('card_consumed','card_cancelled')) "
               "FROM t_action_log i WHERE %s ORDER BY i.log_id DESC LIMIT 100;" % where,
               rows=True)
    out = []
    for cid, actor_, aid, project, payload, marks in rows:
        if project in ("NULL", None):
            project = ""
        try:
            pl = json.loads(payload) if payload and payload != "NULL" else {}
        except ValueError:
            pl = {}
        v = _view(cid, actor_, aid, project, pl, _marks(marks))
        if state and state != "all" and v["state"] != state:
            continue
        out.append(v)
        if len(out) >= limit:
            break
    return out


def catalog():
    """能力目录：宿主据以发现动作，工具描述与校验规格同源（本体）。"""
    out = []
    for aid in SPEC.kinetic_actions():
        a = SPEC.actions[aid]
        family = (a.get("params") or "").replace("params-", "") or None
        out.append({
            "actionId": aid,
            "title": a.get("label") or aid,
            "permission": a.get("permission") or [],
            "prohibition": a.get("prohibition") or [],
            "duty": a.get("duty") or [],
            "params": family,
            "hitlRequired": a.get("hitl_required"),
            "guards": a.get("guards") or [],
            "appliesTo": a.get("applies_to") or [],
            "fields": _field_spec(aid),
        })
    return out


# ---------------- 授权码（A-03 的 duty） ----------------

def auth_code_issue(trace, issuer_roles, project, code, actor="role-B"):
    if "role-B" not in (issuer_roles or []):
        return None, ("prohibition", "仅管理者（role-B）可签发授权码", 403)
    if not code:
        code = "AC" + uuid.uuid4().hex[:10].upper()
    log(trace, None, actor, "A-03", project, "auth_code_issue", "pass",
        {"code": code, "issuedBy": "role-B"})
    return code, None


def auth_code_valid(code, project):
    if not code or not project:
        return False
    issues = sql("SELECT payload FROM t_action_log WHERE event_type='auth_code_issue' "
                 "AND project_id=%s;" % _q(project), rows=True)
    hit = False
    for r in issues:
        pl = json.loads(r[0]) if r[0] and r[0] != "NULL" else {}
        if pl.get("code") == code:
            hit = True
            break
    if not hit:
        return False
    used = sql("SELECT COUNT(*) FROM t_action_log WHERE event_type='auth_code_used' "
               "AND project_id=%s AND JSON_UNQUOTE(JSON_EXTRACT(payload,'$.code'))=%s;"
               % (_q(project), _q(code)), rows=True)
    return not (used and used[0][0] not in ("0", "NULL", ""))


# ---------------- 转发 ----------------

def idem_key(action_id, params):
    tpl = (SPEC.actions.get(action_id) or {}).get("idem_key") or "{projectId}"
    return re.sub(r"\{(\w+)\}", lambda m: str(params.get(m.group(1)) or ""), tpl)


def forward(action_id, project, params, trace):
    b = (BINDING["actions"] or {}).get(action_id)
    if not b:
        return None, {"code": "binding_missing", "detail": action_id}
    url = BINDING["base"][b["backend"]] + b["path"].format(id=urllib.parse.quote(str(project), safe=""))
    body = {}
    if params.get("projectName"):
        body["projectName"] = params["projectName"]
    if params.get("projectCode"):
        body["projectCode"] = params["projectCode"]
    if params.get("amount") is not None:
        body["amount"] = params["amount"]
    if params.get("date"):
        body["date"] = params["date"]
    if params.get("voucherId"):
        body["docNo"] = params["voucherId"]
    if params.get("bankRef"):
        body["bankRef"] = params["bankRef"]
    if action_id == "A-10":
        body["conclusion"] = params.get("conclusion") or "pass"
    if action_id == "A-03":
        body["reason"] = params.get("reason") or "void"

    req = urllib.request.Request(
        url, data=json.dumps(body, ensure_ascii=False).encode("utf-8"),
        headers={"Content-Type": "application/json",
                 "Idempotency-Key": urllib.parse.quote(idem_key(action_id, params), safe=":"),
                 "X-Audit-Ref": trace},
        method="POST")
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.status, json.loads(r.read() or b"{}")
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read() or b"{}")
        except Exception:
            return e.code, {"code": "upstream_error"}
    except Exception as e:
        return None, {"code": "upstream_unreachable", "detail": str(e)[:120]}


def check_receipt(action_id, http, receipt):
    """回执校验：ontoState 必须与 binding 声明的目标态一致（完成类），否则视为失败。"""
    if http is None:
        return False, "外部不可达", 502
    if 400 <= http < 500:
        # 上游业务拒绝：透传状态码，不折叠成 502
        return False, receipt.get("code") or ("upstream_%d" % http), http
    if http >= 500:
        return False, receipt.get("code") or "upstream_%d" % http, 502
    expect = (BINDING["actions"].get(action_id) or {}).get("expect_onto")
    if not expect:
        return True, None, 200
    got = ((receipt or {}).get("authoritative") or {}).get("ontoState")
    if got != expect:
        return False, "回执状态不符：期望 %s，实际 %s" % (expect, got), 502
    return True, None, 200


# ---------------- 编排 ----------------

def _actor_id(operator):
    return (operator or {}).get("id") or "anonymous"


def _principal(operator):
    """令牌 → (actor, [role], IdentityError|None)。actor 用令牌里的 userId，不信请求自称。"""
    op = operator or {}
    try:
        p = identity.resolve(op.get("tokenJti"), op.get("id"))
    except identity.IdentityError as e:
        return op.get("id") or "anonymous", None, e
    return p["userId"], [p["role"]], None


def _project_of(params):
    p = (params or {}).get("projectId")
    if not p:
        return ""
    return re.split(r"[#/]", str(p))[-1]


PROJECT_CODE_RE = re.compile(r"^[A-Za-z0-9_.\-]{1,64}$")


def _create_project(name, code):
    """A-01 签约登记建项目档：分配内部序号（自增 id），返回 (pid_str, None) 或 (None, (code, why))。"""
    nm = str(name if name is not None else "").strip()
    if not (1 <= len(nm) <= 256) or any(ord(ch) < 32 for ch in nm):
        return None, ("param_invalid", "projectName 非法（1..256 字，禁控制字符，支持中文）")
    cd = str(code).strip() if code not in (None, "") else None
    if cd is not None and not PROJECT_CODE_RE.match(cd):
        return None, ("param_invalid", "projectCode 非法（非空时须为 1..64 位字母数字_.-）")
    try:
        rows = sql("INSERT INTO t_project (project_name, project_code) VALUES (%s, %s);"
                   " SELECT LAST_INSERT_ID();" % (_q(nm), _q(cd)), rows=True)
    except SqlError as e:
        if e.errno == 1062:
            return None, ("project_code_duplicate", "项目编号已存在，不能重复建档")
        return None, ("project_create_failed", (e.stderr or "建档失败")[:120])
    pid = rows[-1][0] if rows else None
    if not pid:
        return None, ("project_create_failed", "未取到内部序号")
    return str(pid), None


def handle_call(action_id, operator, params, auth_code):
    trace = uuid.uuid4().hex
    actor, roles, ierr = _principal(operator)
    project = _project_of(params)
    if ierr:
        log(trace, None, actor, action_id, project, "gate_reject", "reject",
            {"stage": "identity", "code": ierr.code, "detail": ierr.detail[:160]})
        out = dict(ierr.payload(), stage="identity", traceId=trace)
        return ierr.status, out

    if project and not project.isdigit():
        inv = [{"field": "projectId", "value": project, "why": "须为内部序号（数字）或实例 IRI"}]
        log(trace, None, actor, action_id, "", "gate_reject", "reject",
            {"stage": "param", "code": "param_invalid", "invalid": inv})
        return 400, {"status": "rejected", "stage": "param", "traceId": trace,
                     "code": "param_invalid", "invalid": inv}

    duty_ok = True
    if action_id == "A-03":
        duty_ok = auth_code_valid(auth_code, project) or None

    r = gate.authorize(SPEC, action_id, roles, auth_code_ok=duty_ok)
    if not r["ok"]:
        log(trace, None, actor, action_id, project, "gate_reject", "reject",
            {"stage": "auth", "code": r["code"], "reason": r.get("reason")})
        return r.get("http", 403), {"status": "rejected", "stage": "auth", "traceId": trace,
                                    "code": r["code"], "reason": r.get("reason"),
                                    "detail": r.get("detail")}

    v = gate.validate(SPEC, action_id, params, BINDING.get("required_extra"))
    if v["code"] == "param_invalid":
        log(trace, None, actor, action_id, project, "gate_reject", "reject",
            {"stage": "param", "code": v["code"], "invalid": v["invalid"]})
        return 400, {"status": "rejected", "stage": "param", "traceId": trace,
                     "code": "param_invalid", "invalid": v["invalid"]}

    # A-01 签约登记：受理即建档并分配内部序号（projectName 已给出时；未给出则先出卡补录）
    if action_id == "A-01" and not project:
        pname = (v.get("params") or {}).get("projectName")
        if pname:
            pid, perr = _create_project(pname, (v.get("params") or {}).get("projectCode"))
            if perr:
                pcode, pwhy = perr
                log(trace, None, actor, action_id, "", "gate_reject", "reject",
                    {"stage": "project_create", "code": pcode, "detail": pwhy})
                return (400 if pcode == "param_invalid" or pcode == "project_code_duplicate" else 500), {
                    "status": "rejected", "stage": "project", "traceId": trace,
                    "code": pcode, "why": pwhy}
            project = pid
            params["projectId"] = project
            if isinstance(v.get("params"), dict):
                v["params"]["projectId"] = project

    if v["code"] == "param_missing":
        cid, exp = card_open(trace, actor, action_id, project, "fill", v["missing"],
                             v.get("params") or {})
        view = card_view(cid) or {}
        view["traceId"] = trace
        return 200, view

    # 需人工确认：required=true / conditional 一律出确认卡（卡片只补参数与确认，不授权）
    req = SPEC.actions[action_id]["hitl_required"]
    if req in ("true", "conditional"):
        cid, exp = card_open(trace, actor, action_id, project, "confirm", [],
                             v.get("params") or {})
        view = card_view(cid) or {}
        view["traceId"] = trace
        return 200, view

    return _judge_and_forward(trace, actor, action_id, project, v.get("params") or {})


def _field_spec(action_id, present=None):
    ps = SPEC.param_set_of(action_id)
    if not ps:
        return []
    out = []
    for f in ps["active"]:
        out.append({"name": f["name"], "label": f["desc"] or f["name"],
                    "type": f["type"], "required": f["required"],
                    "enum": [re.sub(r"^[a-z]+-", "", e) for e in f["enum"]],
                    "order": f["order"], "desc": f["desc"],
                    "value": (present or {}).get(f["name"])})
    return out


def _judge_and_forward(trace, actor, action_id, project, params):
    g = gate.precondition(SPEC, action_id, project, gate.make_ask_fn())
    if not g["ok"]:
        log(trace, None, actor, action_id, project, "gate_reject", "reject",
            {"stage": "precond", "code": g["code"], "failures": g.get("failures")})
        return g.get("http", 409), {"status": "rejected", "stage": "precond", "traceId": trace,
                                    "code": g["code"], "failures": g.get("failures"),
                                    "skipped": g.get("skipped")}

    http, receipt = forward(action_id, project, params, trace)
    good, why, out_code = check_receipt(action_id, http, receipt)
    if not good:
        log(trace, None, actor, action_id, project, "forward_fail", "error",
            {"code": receipt.get("code"), "why": why, "upstream": http, "receipt": receipt})
        return (409 if out_code == 409 or 400 <= out_code < 500 else 502), {
            "status": "rejected", "stage": "forward", "traceId": trace,
            "code": "forward_rejected" if 400 <= out_code < 500 else "forward_failed",
            "why": why, "upstream": receipt}

    log(trace, None, actor, action_id, project, "forward_ok", "pass",
        {"receipt": receipt})
    if action_id == "A-03":
        log(trace, None, actor, action_id, project, "auth_code_used", "pass",
            {"code": params.get("authCode")})
    return 200, {"status": "applied", "traceId": trace, "actionId": action_id,
                 "project": project, "receipt": receipt,
                 "skipped": [s["shape"] for s in g.get("skipped", [])]}


def handle_card(action_id, operator, card_id, fields, auth_code):
    trace = uuid.uuid4().hex
    actor, roles, ierr = _principal(operator)
    if ierr:
        log(trace, card_id, _actor_id(operator), action_id, None, "gate_reject", "reject",
            {"stage": "identity", "code": ierr.code, "detail": ierr.detail[:160]})
        out = dict(ierr.payload(), stage="identity", traceId=trace)
        return ierr.status, out

    info = card_info(card_id)
    if not info:
        return 404, {"status": "rejected", "code": "card_not_found", "traceId": trace}
    project = info["project"]
    if info["action_id"] != action_id:
        return 409, {"status": "rejected", "code": "card_mismatch", "traceId": trace,
                     "why": "卡片属于 %s" % info["action_id"]}
    if info["actor"] != actor:
        return 409, {"status": "rejected", "code": "card_mismatch", "traceId": trace,
                     "why": "卡片属于他人"}

    st = card_state(card_id)
    if st == "consumed":
        return 409, {"status": "rejected", "code": "card_consumed", "traceId": trace}
    if st == "cancelled":
        return 409, {"status": "rejected", "code": "card_cancelled", "traceId": trace}
    if st != "open":
        return 404, {"status": "rejected", "code": "card_not_found", "traceId": trace}

    exp = info["payload"].get("expires_at")
    if exp and datetime.strptime(exp, "%Y-%m-%d %H:%M:%S") < datetime.now():
        log(trace, None, actor, action_id, project, "gate_reject", "reject",
            {"stage": "card", "code": "card_expired", "cardId": card_id})
        return 409, {"status": "rejected", "code": "card_expired", "traceId": trace,
                     "expiresAt": exp}

    duty_ok = True
    if action_id == "A-03":
        duty_ok = auth_code_valid(auth_code, project) or None
    r = gate.authorize(SPEC, action_id, roles, auth_code_ok=duty_ok)
    if not r["ok"]:
        return r.get("http", 403), {"status": "rejected", "stage": "auth", "code": r["code"],
                                    "traceId": trace, "reason": r.get("reason")}

    params = dict(info["payload"].get("present_map") or {})
    for k, v in (fields or {}).items():
        if k == "_confirm":
            continue
        params[k] = v
    params["projectId"] = project

    mode = info["payload"].get("mode", "fill")
    if mode == "confirm" and (fields or {}).get("_confirm") is not True:
        return 400, {"status": "rejected", "code": "confirm_required", "traceId": trace,
                     "why": "确认卡须提交 _confirm=true"}

    v = gate.validate(SPEC, action_id, params, BINDING.get("required_extra"))
    if v["code"] == "param_missing":
        log(trace, None, actor, action_id, project, "gate_reject", "reject",
            {"stage": "param", "code": "card_incomplete", "missing": [m["field"] for m in v["missing"]]})
        return 400, {"status": "rejected", "code": "card_incomplete", "traceId": trace,
                     "missing": [m["field"] for m in v["missing"]],
                     "why": "补齐后请重开卡片"}
    if v["code"] == "param_invalid":
        log(trace, None, actor, action_id, project, "gate_reject", "reject",
            {"stage": "param", "code": "param_invalid", "invalid": v["invalid"]})
        return 400, {"status": "rejected", "code": "param_invalid", "traceId": trace,
                     "invalid": v["invalid"]}

    # A-01 签约登记：出卡时尚未建档（卡上无序号）→ 此时字段齐全，建档并分配内部序号
    if action_id == "A-01" and not project:
        pid, perr = _create_project((v.get("params") or {}).get("projectName"),
                                    (v.get("params") or {}).get("projectCode"))
        if perr:
            pcode, pwhy = perr
            log(trace, card_id, actor, action_id, "", "gate_reject", "reject",
                {"stage": "project_create", "code": pcode, "detail": pwhy})
            return (400 if pcode in ("param_invalid", "project_code_duplicate") else 500), {
                "status": "rejected", "stage": "project", "code": pcode,
                "traceId": trace, "why": pwhy}
        project = pid
        v["params"]["projectId"] = project

    # 抢占：插入 card_consumed，唯一约束挡住并发第二次
    won = log_try(trace, card_id, actor, action_id, project, "card_consumed", "pass",
                  {"fields": fields, "mode": mode})
    if not won:
        return 409, {"status": "rejected", "code": "card_consumed", "traceId": trace}

    return _judge_and_forward(trace, actor, action_id, project, v["params"])


# ---------------- 取消（卡片归属人撤卡，不产生业务后果） ----------------

def handle_card_cancel(action_id, operator, card_id, reason=None):
    """取消只撤卡，不写业务数据、不调外部。归属人本人可撤，幂等。"""
    trace = uuid.uuid4().hex
    actor, _roles_, ierr = _principal(operator)
    if ierr:
        out = dict(ierr.payload(), stage="identity", traceId=trace)
        return ierr.status, out
    info = card_info(card_id)
    if not info:
        return 404, {"status": "rejected", "code": "card_not_found", "traceId": trace}
    if info["action_id"] != action_id:
        return 409, {"status": "rejected", "code": "card_mismatch", "traceId": trace,
                     "why": "卡片属于 %s" % info["action_id"]}
    if info["actor"] != actor:
        return 409, {"status": "rejected", "code": "card_mismatch", "traceId": trace,
                     "why": "卡片属于他人"}
    st = card_state(card_id)
    if st == "consumed":
        return 409, {"status": "rejected", "code": "card_consumed", "traceId": trace}
    if st == "cancelled":
        return 200, {"status": "cancelled", "cardId": card_id, "state": "cancelled",
                     "actionId": action_id, "traceId": trace, "replayed": True}

    exp = info["payload"].get("expires_at")
    if exp and datetime.strptime(exp, "%Y-%m-%d %H:%M:%S") < datetime.now():
        return 409, {"status": "rejected", "code": "card_expired", "traceId": trace,
                     "expiresAt": exp}

    ok = log_try(trace, card_id, actor, action_id, info["project"], "card_cancelled",
                 "pass", {"reason": reason})
    return 200, {"status": "cancelled", "cardId": card_id, "state": "cancelled",
                 "actionId": action_id, "traceId": trace, "replayed": not ok}


# ---------------- HTTP ----------------

def _auth_code(body):
    """authCode 在本体里是 params-void 的声明参数，因此优先从 params 取；顶层保留兼容。"""
    p = body.get("params") or {}
    return p.get("authCode") or body.get("authCode")


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "T3Gate/1.0"

    def log_message(self, fmt, *args):
        pass

    def _send(self, code, obj):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        try:
            refresh_spec()
            return self._get()
        except SpecUnavailable as e:
            return self._send(503, {"status": "rejected", "code": "dependency_unavailable",
                                    "reason": "本体判据加载失败", "detail": str(e)})
        except Exception as e:
            import traceback
            traceback.print_exc()
            return self._send(500, {"status": "error", "code": "internal_error",
                                    "detail": str(e)[:200]})

    def _get(self):
        u = urllib.parse.urlparse(self.path)
        path = u.path
        qs = urllib.parse.parse_qs(u.query or "")

        if path == "/health":
            n = sql("SELECT COUNT(*) FROM t_action_log;", rows=True)
            acts = len(SPEC.kinetic_actions())
            open_cards = list_cards(None, "open", 100)
            return self._send(200, {"ok": True, "actions": acts,
                                    "logRows": int(n[0][0]) if n else 0,
                                    "openCards": len(open_cards),
                                    "base": BINDING["base"]})
        if path == "/pmg/kinetic/v1/actions":
            return self._send(200, {"actions": catalog()})
        if path == "/pmg/kinetic/v1/cards":
            operator = {"id": (qs.get("operator") or [None])[0]}
            state = (qs.get("state") or ["open"])[0]
            try:
                limit = min(100, max(1, int((qs.get("limit") or ["20"])[0])))
            except ValueError:
                limit = 20
            if state not in ("open", "consumed", "cancelled", "expired", "all"):
                return self._send(400, {"status": "rejected", "code": "bad_state",
                                        "allowed": ["open", "consumed", "cancelled",
                                                    "expired", "all"]})
            cards = list_cards(operator if operator.get("id") else None, state, limit)
            return self._send(200, {"count": len(cards), "state": state, "cards": cards})
        m = re.match(r"^/pmg/kinetic/v1/cards/([A-Za-z0-9]+)$", path)
        if m:
            v = card_view(m.group(1))
            if not v:
                return self._send(404, {"status": "rejected", "code": "card_not_found"})
            return self._send(200, v)
        m = re.match(r"^/log/([A-Za-z0-9]+)$", self.path)
        if m:
            rows = sql("SELECT ts,event_type,outcome,actor,payload FROM t_action_log "
                       "WHERE card_id=%s ORDER BY log_id;" % _q(m.group(1)), rows=True)
            return self._send(200, {"cardId": m.group(1), "events": [
                {"ts": r[0], "event": r[1], "outcome": r[2], "actor": r[3],
                 "payload": json.loads(r[4]) if r[4] not in ("NULL", "") else {}} for r in rows]})
        return self._send(404, {"status": "rejected", "code": "not_found"})

    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        if n > 262144:
            return self._send(413, {"status": "rejected", "code": "too_large"})
        try:
            body = json.loads(self.rfile.read(n).decode("utf-8") or "{}")
        except Exception:
            return self._send(400, {"status": "rejected", "code": "bad_json"})

        if self.path == "/pmg/kinetic/v1/authcodes":
            actor, roles, ierr = _principal(body.get("operator"))
            if ierr:
                return self._send(ierr.status, dict(ierr.payload(), stage="identity"))
            code, err = auth_code_issue(uuid.uuid4().hex, roles,
                                        body.get("projectCode"), body.get("code"), actor)
            if err:
                return self._send(err[2], {"status": "rejected", "code": err[0], "reason": err[1]})
            return self._send(200, {"status": "issued", "code": code})

        try:
            refresh_spec()
            return self._route(body)
        except SpecUnavailable as e:
            return self._send(503, {"status": "rejected", "code": "dependency_unavailable",
                                    "reason": "本体判据加载失败", "detail": str(e)})
        except Exception as e:  # 兜底：任何未预期异常都返回结构化 500，不断开连接
            import traceback
            traceback.print_exc()
            return self._send(500, {"status": "error", "code": "internal_error",
                                    "detail": str(e)[:200]})

    def _route(self, body):
        m = re.match(r"^/pmg/kinetic/v1/actions/(A-\d\d)/card/cancel$", self.path)
        if m:
            code, obj = handle_card_cancel(m.group(1), body.get("operator"),
                                           body.get("cardId"), body.get("reason"))
            return self._send(code, obj)

        m = re.match(r"^/pmg/kinetic/v1/actions/(A-\d\d)/card$", self.path)
        if m:
            code, obj = handle_card(m.group(1), body.get("operator"), body.get("cardId"),
                                    body.get("fields"), _auth_code(body))
            return self._send(code, obj)

        m = re.match(r"^/pmg/kinetic/v1/actions/(A-\d\d)$", self.path)
        if m:
            code, obj = handle_call(m.group(1), body.get("operator"),
                                    body.get("params"), _auth_code(body))
            return self._send(code, obj)

        return self._send(404, {"status": "rejected", "code": "unknown_route"})


def main():
    boot()
    # 判据按请求实时加载，启动期只做一次可达性探针（失败不阻断启动，请求期 fail-closed）
    try:
        probe = spec_mod.Spec.load()
        n_act = len(probe.kinetic_actions())
    except Exception:
        n_act = -1
    print("T3 gate on http://127.0.0.1:%d  actions=%d (spec: realtime per request)"
          % (PORT, n_act))
    ThreadingHTTPServer(("127.0.0.1", PORT), H).serve_forever()


if __name__ == "__main__":
    main()
