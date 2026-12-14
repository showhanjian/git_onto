#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
T2 闸门 v3（精简版）：输入为单条 SPARQL，运行期两道闸门

链路
  1 主体解析：user_id + token_jti 查 t_user_token，角色不由请求体声明
  2 事前登记（闸门②前半）：先写 register 事件拿 reg_no，再判定与执行；失败也留痕
  3 角色准入（闸门①）：t_query_role.can_query = 1 才放行（role-A / role-B）
  4 形态前置（非闸门）：仅 SELECT、禁写关键字、无 LIMIT 时补默认上限
  5 执行后写 result（闸门②后半）：只存行数与结果摘要，不落结果数据

依赖：docker CLI（mariadb 客户端在容器内）、stdlib urllib
"""
import hashlib
import json
import os
import re
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

BASE = os.path.dirname(os.path.abspath(__file__))
TPL_PATH = os.path.join(BASE, "templates.json")
GRAPHDB = os.environ.get("PMG_GRAPHDB", "http://localhost:7200/repositories/pmg-vkg")
CONTAINER = os.environ.get("PMG_MYSQL_CONTAINER", "pmg-mysql")

DB = {
    "gov":   ("pmg_gov",   "pmg_gov_app",   "pmg_gov_2026"),
    "audit": ("pmg_audit", "pmg_audit_app", "pmg_audit_2026"),
    "ro":    ("pmg",       "pmg_ro",        "pmg_ro_2026"),
}


def sql(which, stmt, timeout=30):
    """以指定账号在容器内执行 SQL；返回 (rows|None, err|None)"""
    db, user, pwd = DB[which]
    cmd = [
        "docker", "exec", "-i", "-e", "MYSQL_PWD=" + pwd, CONTAINER,
        "mariadb", "-u" + user, "--default-character-set=utf8mb4",
        "-N", "-B", "-D", db,
    ]
    try:
        p = subprocess.run(cmd, input=stmt, capture_output=True, text=True,
                           encoding="utf-8", timeout=timeout)
    except subprocess.TimeoutExpired:
        return None, "sql_timeout"
    if p.returncode != 0:
        return None, (p.stderr or "").strip()
    rows = [line.split("\t") for line in p.stdout.splitlines() if line != ""]
    return rows, None


def lit(s):
    """文本统一走 HEX，避免引号/换行/中文转义问题"""
    if s is None:
        return "NULL"
    return "CONVERT(UNHEX('%s') USING utf8mb4)" % s.encode("utf-8").hex()


def num(v):
    return "NULL" if v is None else str(int(v))


def audit_append(event, req, user, role, template, slots, scope, intent, sparql,
                 decision, reason, status, rows, digest, elapsed, ip):
    v = [
        lit(event), lit(req), lit(user), lit(role), lit(template),
        lit(json.dumps(slots, ensure_ascii=False) if slots else None),
        lit(json.dumps(scope, ensure_ascii=False) if scope is not None else None),
        lit(intent), lit(sparql), lit(decision), lit(reason),
        num(status), num(rows), lit(digest), num(elapsed),
        lit(TPL["mapping_version"]), lit(TPL["onto_version"]), lit(ip),
    ]
    out, err = sql("audit", "CALL pmg_audit.sp_audit_append(%s);" % ",".join(v))
    if err:
        raise RuntimeError("audit_append_failed: " + err)
    return out[0][0] if out else None


def load_templates():
    with open(TPL_PATH, encoding="utf-8") as f:
        return json.load(f)


TPL = load_templates()


def gate_config():
    rows, err = sql("gov", "SELECT cfg_key, cfg_value FROM t_gate_config;")
    cfg = {"scope_mode": "off", "max_rows": "200", "reg_ttl_sec": "300"}
    if not err:
        cfg.update({r[0]: r[1] for r in rows})
    return cfg


def resolve_principal(user_id, token_jti):
    stmt = ("SELECT user_id, role, org_code FROM t_user_token "
            "WHERE user_id=%s AND token_jti=%s AND status='active';"
            % (lit(user_id), lit(token_jti)))
    rows, err = sql("gov", stmt)
    if err or not rows:
        return None, err or "token_invalid"
    return {"user_id": rows[0][0], "role": rows[0][1], "org_code": rows[0][2]}, None


def role_info(role):
    rows, err = sql("gov", "SELECT onto_local,label,can_query,can_audit "
                           "FROM t_query_role WHERE role=%s;" % lit(role))
    if err or not rows:
        return None, err or "role_unknown"
    return {"onto": rows[0][0], "label": rows[0][1],
            "can_query": rows[0][2] == "1", "can_audit": rows[0][3] == "1"}, None


WRITE_KW = re.compile(r"\b(INSERT|DELETE|LOAD|CLEAR|DROP|CREATE|ADD|MOVE|COPY|WITH)\b", re.I)


def prepare(sparql, max_rows):
    """形态前置（非闸门）：仅 SELECT、禁写关键字、无 LIMIT 时补默认上限。
    只做"能否安全执行"的形状判断，不做谓词白名单——自由 SPARQL 下不存在白名单。"""
    q = (sparql or "").strip()
    if not q:
        return None, "sparql_empty"
    if WRITE_KW.search(q):
        return None, "sparql_not_read_only"
    if not re.search(r"\bSELECT\b", q, re.I):
        return None, "sparql_not_select"
    if not re.search(r"\bLIMIT\b", q, re.I):
        q = q.rstrip().rstrip(";") + "\nLIMIT %d" % max_rows
    return q, None


def sparql_query(query):
    url = GRAPHDB + "?" + urllib.parse.urlencode({"query": query})
    req = urllib.request.Request(url, headers={"Accept": "application/sparql-results+json"})
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            data = json.loads(r.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return None, "http_%s: %s" % (e.code, e.read().decode("utf-8", "ignore")[:300])
    except Exception as e:  # noqa: BLE001
        return None, "exec_error: %s" % e
    return [{k: v["value"] for k, v in b.items()} for b in data["results"]["bindings"]], None


def query(user_id, token_jti, sparql, intent="", client_ip="127.0.0.1"):
    """输入为单条 SPARQL；两道闸门：① 角色准入、② 事前登记与结果留痕
    返回 dict：reg_no / http_status / decision / reason / rows / sparql / audit_seq"""
    t0 = time.time()
    req_id = uuid.uuid4().hex[:26].upper()
    cfg = gate_config()
    plan = {"chars": len(sparql or ""),
            "sha256_16": hashlib.sha256((sparql or "").encode("utf-8")).hexdigest()[:16]}
    result = {
        "reg_no": req_id, "http_status": 200, "decision": None, "reason": None,
        "rows": [], "sparql": None, "audit_seq": [], "user_id": user_id,
    }

    def deny(status, reason, role, sparql_text=None):
        result.update(http_status=status, decision="deny", reason=reason)
        result["audit_seq"].append(audit_append(
            "result", req_id, user_id, role, "RAW_SPARQL", plan, None, intent,
            sparql if sparql_text is None else sparql_text, "deny", reason, status,
            0, None, int((time.time() - t0) * 1000), client_ip))
        return result

    # ---- 1 主体解析 ----
    principal, err = resolve_principal(user_id, token_jti)
    if err:
        result["audit_seq"].append(audit_append(
            "register", req_id, user_id, "unknown", "RAW_SPARQL", plan, None, intent,
            sparql, None, None, 0, None, None, 0, client_ip))
        return deny(401, "auth:" + err, "unknown")
    role = principal["role"]

    # ---- 2 事前登记（闸门②前半）：先写登记，再判定与执行 ----
    result["audit_seq"].append(audit_append(
        "register", req_id, user_id, role, "RAW_SPARQL", plan, None, intent,
        sparql, None, None, 0, None, None, 0, client_ip))

    # ---- 3 角色准入（闸门①）----
    info, err = role_info(role)
    if err:
        return deny(403, err, role)
    if not info["can_query"]:
        return deny(403, "role_not_permitted:" + role, role)

    # ---- 4 形态前置（非闸门）：仅 SELECT、禁写、补默认 LIMIT ----
    q, bad = prepare(sparql, int(cfg.get("max_rows", "200")))
    if bad:
        return deny(400, bad, role)

    # ---- 5 行级范围：自由 SPARQL 无法注入，开关一旦打开即拒绝 ----
    if cfg.get("scope_mode") == "on":
        return deny(403, "scope_unsupported:free_sparql", role, q)

    # ---- 6 执行 + 结果留痕（闸门②后半）----
    result["sparql"] = q
    rows, err = sparql_query(q)
    if err:
        result.update(http_status=502, decision="deny", reason="exec:" + err[:120])
        result["audit_seq"].append(audit_append(
            "result", req_id, user_id, role, "RAW_SPARQL", plan, None, intent,
            q, "deny", result["reason"], 502, 0, None,
            int((time.time() - t0) * 1000), client_ip))
        return result

    digest = hashlib.sha256(
        json.dumps(rows, ensure_ascii=False, sort_keys=True).encode("utf-8")).hexdigest()

    result.update(decision="allow", rows=rows)
    result["audit_seq"].append(audit_append(
        "result", req_id, user_id, role, "RAW_SPARQL", plan, None, intent,
        q, "allow", None, 200, len(rows), digest,
        int((time.time() - t0) * 1000), client_ip))
    return result


def audit_lookup(user_id, token_jti, target_reg=None, limit=20, client_ip="127.0.0.1"):
    """审计员通道：只读留痕，不看业务数据；本次查看本身也留痕"""
    t0 = time.time()
    req_id = uuid.uuid4().hex[:26].upper()
    slots = {"target_reg": target_reg, "limit": limit}
    principal, err = resolve_principal(user_id, token_jti)
    if err:
        return {"http_status": 401, "decision": "deny", "reason": "auth:" + err, "rows": []}
    role = principal["role"]
    info, err = role_info(role)
    if err or not info["can_audit"]:
        return {"http_status": 403, "decision": "deny",
                "reason": "audit_not_permitted:" + role, "rows": []}

    audit_append("register", req_id, user_id, role, "AUDIT_LOOKUP", slots, None,
                 "查看留痕", None, None, None, 0, None, None, 0, client_ip)
    cond = "" if not target_reg else " AND request_id=%s" % lit(target_reg)
    rows, err = sql("audit", (
        "SELECT seq,event_type,request_id,user_id,role,template_id,decision,"
        "deny_reason,row_count,DATE_FORMAT(created_at,'%%Y-%%m-%%d %%H:%%i:%%s') "
        "FROM t_query_log WHERE request_id<>%s%s ORDER BY seq DESC LIMIT %d;"
        % (lit(req_id), cond, int(limit))))
    if err:
        return {"http_status": 500, "decision": "deny", "reason": "audit_read_failed", "rows": []}

    out = [{"seq": r[0], "event": r[1], "reg_no": r[2], "user": r[3], "role": r[4],
            "template": r[5], "decision": r[6], "deny_reason": r[7],
            "row_count": r[8], "at": r[9]} for r in rows]
    audit_append("result", req_id, user_id, role, "AUDIT_LOOKUP", slots, None,
                 "查看留痕", None, "allow", None, 200, len(out), None,
                 int((time.time() - t0) * 1000), client_ip)
    return {"http_status": 200, "decision": "allow", "reg_no": req_id, "rows": out}


if __name__ == "__main__":
    import argparse

    ap = argparse.ArgumentParser()
    ap.add_argument("--user", required=True)
    ap.add_argument("--token", required=True)
    ap.add_argument("--sparql", default="", help="单条 SELECT 查询")
    ap.add_argument("--sparql-file", default="", help="从文件读查询（与 --sparql 二选一）")
    ap.add_argument("--intent", default="")
    ap.add_argument("--audit", action="store_true", help="走审计员通道")
    ap.add_argument("--reg", default=None)
    a = ap.parse_args()
    if a.audit:
        r = audit_lookup(a.user, a.token, a.reg)
    else:
        text = a.sparql
        if not text and a.sparql_file:
            with open(a.sparql_file, encoding="utf-8") as f:
                text = f.read()
        r = query(a.user, a.token, text, a.intent)
    print(json.dumps(r, ensure_ascii=False, indent=2))
