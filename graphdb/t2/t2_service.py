# -*- coding: utf-8 -*-
"""T2 实例查询服务：Instances_Query（:7302）

    POST /instances  {sparql, operatorId, tokenJti}  → {regNo, rows, rowCount, elapsedMs}
    GET  /health                                     → 服务名 / 虚拟库 / 可达性 / 可查角色

链路（顺序不可交换）：
    令牌解析 → 写登记(拿 regNo) → 角色准入 → 形态检查 → 执行 → 结果留痕

两道闸门，都在本体里：
  ① 角色准入：角色必须出现在本体 **A-14「SPARQL 查询」的 odrl:permission** 中
     （当前 role-A / role-B / role-C）。许可集每次从 pmg-def 读，不维护第二份名单。
  ② 事前登记与结果留痕：`register` / `result` 两行写 pmg_audit.t_query_log，
     只追加 + 哈希链（复用 t2_gate.audit_append 的唯一写入口 sp_audit_append）。
     登记在准入之前——被拒的请求也有登记行，这才是「事前」的含义。

不做：模板/槽位/谓词白名单、行级范围注入（自由 SPARQL 无可注入）、结果落库。

环境变量：
    PMG_GRAPHDB_VKG     default http://127.0.0.1:7200/repositories/pmg-vkg
    PMG_GRAPHDB_DEF     default http://127.0.0.1:7200/repositories/pmg-def
    PMG_T2_TIMEOUT      default 60（秒）
    PMG_T2_MAX_ROWS     default 200（未写 LIMIT 时补的上限）
    PMG_MYSQL_CONTAINER default pmg-mysql
    T2_PORT             default 7302
"""

import hashlib
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(ROOT, "common"))

import identity                    # noqa: E402
import sparql_guard                # noqa: E402
import t2_gate as gate2            # noqa: E402

VKG = os.environ.get("PMG_GRAPHDB_VKG", "http://127.0.0.1:7200/repositories/pmg-vkg")
DEF = os.environ.get("PMG_GRAPHDB_DEF", "http://127.0.0.1:7200/repositories/pmg-def")
TIMEOUT = float(os.environ.get("PMG_T2_TIMEOUT", "60"))
MAX_ROWS = int(os.environ.get("PMG_T2_MAX_ROWS", "200"))
PORT = int(os.environ.get("T2_PORT", "7302"))
SERVICE = "pmg-t2-instances"

gate2.GRAPHDB = VKG                     # 复用 t2_gate 的执行函数，指向虚拟库
gate2.CONTAINER = os.environ.get("PMG_MYSQL_CONTAINER", gate2.CONTAINER)

Q_A14_ROLES = """PREFIX pm: <http://example.org/pmg#>
PREFIX odrl: <http://www.w3.org/ns/odrl/2/>
SELECT DISTINCT ?r WHERE { pm:A-14 pm:hasPolicy ?p . ?p odrl:permission [ odrl:assignee ?r ] }"""

_A14 = {"roles": None, "ts": 0.0}


def log(msg):
    sys.stderr.write("[t2] %s\n" % msg)
    sys.stderr.flush()


class Upstream(Exception):
    def __init__(self, kind, detail="", status=None):
        self.kind, self.detail, self.status = kind, detail, status
        super().__init__("%s: %s" % (kind, detail[:200]))


def sparql(url, query, timeout=None):
    data = urllib.parse.urlencode({"query": query}).encode("utf-8")
    req = urllib.request.Request(url, data=data,
                                 headers={"Accept": "application/sparql-results+json"})
    try:
        with urllib.request.urlopen(req, timeout=timeout or TIMEOUT) as r:
            return json.load(r).get("results", {}).get("bindings", []) or []
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "ignore")
        raise Upstream("invalid" if e.code == 400 else "upstream", raw, e.code)
    except urllib.error.URLError as e:
        kind = "timeout" if isinstance(getattr(e, "reason", None), TimeoutError) else "unreachable"
        raise Upstream(kind, str(getattr(e, "reason", e)))
    except (TimeoutError, OSError) as e:
        raise Upstream("timeout", str(e))


def a14_roles(max_age=60.0):
    """角色准入的唯一判据：本体 A-14 的 permission。读不到即 fail-closed。"""
    now = time.time()
    if _A14["roles"] is not None and now - _A14["ts"] < max_age:
        return _A14["roles"]
    rows = sparql(DEF, Q_A14_ROLES, timeout=min(TIMEOUT, 15))
    roles = sorted(r["r"]["value"].split("#")[-1] for r in rows)
    if not roles:
        raise Upstream("upstream", "本体 A-14 未声明任何 permission，拒绝全部查询")
    _A14["roles"], _A14["ts"] = roles, now
    return roles


def rows_of(bindings):
    """bindings（{var:{type,value}}）→ 扁平化行，便于调用方直接用。"""
    return [{k: v.get("value") for k, v in b.items()} for b in bindings]


def digest_of(rows):
    return hashlib.sha256(json.dumps(rows, ensure_ascii=False, sort_keys=True)
                          .encode("utf-8")).hexdigest()


def deny(reg_no, user, role, sparql_text, status, code, why, elapsed=None, ip="127.0.0.1"):
    """拒绝也要有 result 行：计划（register）与事实（result）成对才能对账。
    deny_reason 列宽 128：只放「码 + 摘要」，完整上游报错在响应体里，不入库。"""
    try:
        gate2.audit_append("result", reg_no, user, role, "RAW_SPARQL", None, None, "",
                           sparql_text, "deny", ("%s:%s" % (code, why))[:120], status,
                           0, None, elapsed or 0, ip)
    except RuntimeError as e:
        log("result 留痕失败: %s" % e)
    return status, {"status": "rejected", "regNo": reg_no, "code": code, "detail": why}


def query(body, ip="127.0.0.1"):
    t0 = time.time()
    sparql_text = body.get("sparql") or ""
    reg_no = uuid.uuid4().hex[:26].upper()

    # ---- 1 令牌解析（角色只从令牌来） ----
    try:
        p = identity.resolve(body.get("tokenJti"), body.get("operatorId"))
    except identity.IdentityError as e:
        return e.status, dict(e.payload(), regNo=reg_no)
    user, role = p["userId"], p["role"]

    # ---- 2 事前登记（闸门②前半）：写不进就不执行 ----
    plan = {"chars": len(sparql_text),
            "sha256_16": hashlib.sha256(sparql_text.encode("utf-8")).hexdigest()[:16]}
    try:
        gate2.audit_append("register", reg_no, user, role, "RAW_SPARQL", plan, None, "",
                           sparql_text, None, None, 0, None, None, 0, ip)
    except RuntimeError as e:
        log("登记失败，拒绝执行: %s" % e)
        return 503, {"status": "error", "regNo": reg_no, "code": "audit_unavailable",
                     "detail": "事前登记写不进，按 fail-closed 拒绝执行"}

    # ---- 3 角色准入（闸门①）：角色 ∈ 本体 A-14 permission ----
    try:
        allowed = a14_roles()
    except Upstream as e:
        log("准入判据不可用: %s" % e.detail[:120])
        return deny(reg_no, user, role, sparql_text, 503, "dependency_unavailable",
                    "定义库不可达，无法读取查询许可", int((time.time() - t0) * 1000), ip)
    if role not in allowed:
        return deny(reg_no, user, role, sparql_text, 403, "no_permission",
                    "角色 %s 不在 A-14 许可内（%s）" % (role, ",".join(allowed)),
                    int((time.time() - t0) * 1000), ip)

    # ---- 4 形态检查（非闸门）：单条、只读、补上限 ----
    ok, code, why = sparql_guard.analyze(sparql_text)
    if not ok:
        return deny(reg_no, user, role, sparql_text, 400, code, why,
                    int((time.time() - t0) * 1000), ip)
    q = sparql_guard.ensure_limit(sparql_text, MAX_ROWS)

    # ---- 5 执行 ----
    try:
        bindings = sparql(VKG, q)
    except Upstream as e:
        elapsed = int((time.time() - t0) * 1000)
        if e.kind == "timeout":
            return deny(reg_no, user, role, q, 504, "timeout", "虚拟库超时（%ss）" % TIMEOUT, elapsed, ip)
        if e.kind == "unreachable":
            return deny(reg_no, user, role, q, 503, "dependency_unavailable",
                        "虚拟库不可达: %s" % e.detail[:160], elapsed, ip)
        return deny(reg_no, user, role, q, 502, "rewrite_unavailable",
                    "不可下推或执行失败: %s" % e.detail[-300:], elapsed, ip)

    rows = rows_of(bindings)
    elapsed = int((time.time() - t0) * 1000)

    # ---- 6 结果留痕（闸门②后半）：只存行数与摘要，不落数据 ----
    try:
        gate2.audit_append("result", reg_no, user, role, "RAW_SPARQL", plan, None, "",
                           q, "allow", None, 200, len(rows), digest_of(rows), elapsed, ip)
    except RuntimeError as e:
        log("结果留痕失败: %s" % e)
        return 503, {"status": "error", "regNo": reg_no, "code": "audit_unavailable",
                     "detail": "结果留痕写不进，不返回数据（避免无痕交付）"}

    return 200, {"regNo": reg_no, "rows": rows, "rowCount": len(rows), "elapsedMs": elapsed}


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "T2Instances/1.0"

    def log_message(self, fmt, *args):
        pass

    def _send(self, code, obj):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def _body(self):
        n = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(n) if n else b""
        if not raw:
            return {}
        v = json.loads(raw.decode("utf-8"))
        return v if isinstance(v, dict) else {}

    def do_GET(self):
        try:
            if urllib.parse.urlparse(self.path).path != "/health":
                return self._send(404, {"status": "rejected", "code": "not_found"})
            reachable, roles, ver = True, None, None
            try:
                a14_roles(0)
            except Upstream as e:
                reachable = False
                roles = str(e.detail)[:120]
            else:
                roles = _A14["roles"]
            try:
                ver = sparql(DEF, "SELECT ?v WHERE { ?s <http://www.w3.org/2002/07/owl#versionInfo> ?v } LIMIT 1",
                             timeout=10)[0]["v"]["value"]
            except (Upstream, IndexError, KeyError):
                ver = None
            return self._send(200, {"ok": reachable, "service": SERVICE, "repository": VKG,
                                    "defRepository": DEF, "reachable": reachable,
                                    "queryRoles": roles, "ontologyVersion": ver}) 
        except Exception as e:                     # 兜底：结构化 500
            import traceback
            traceback.print_exc()
            return self._send(500, {"status": "error", "code": "internal_error", "detail": str(e)[:200]})

    def do_POST(self):
        try:
            if urllib.parse.urlparse(self.path).path != "/instances":
                return self._send(404, {"status": "rejected", "code": "not_found"})
            body = self._body()
        except ValueError as e:
            return self._send(400, {"status": "rejected", "code": "bad_request", "detail": str(e)[:200]})
        try:
            code, obj = query(body, self.client_address[0] if self.client_address else "127.0.0.1")
            return self._send(code, obj)
        except Exception as e:
            import traceback
            traceback.print_exc()
            return self._send(500, {"status": "error", "code": "internal_error", "detail": str(e)[:200]})


def main():
    log("started service=%s port=%d vkg=%s def=%s maxRows=%d timeout=%ss"
        % (SERVICE, PORT, VKG, DEF, MAX_ROWS, TIMEOUT))
    ThreadingHTTPServer(("127.0.0.1", PORT), H).serve_forever()


if __name__ == "__main__":
    main()
