# -*- coding: utf-8 -*-
"""T1 语义供给服务：Context_Discover（:7301）

    POST /context   {sparql}  → {bindings, rowCount, elapsedMs}
    GET  /health    → 服务名 / 定义库版本 / 可达性

职责边界（与 design.md §6.2 一致）：
  · 只做一件事：把一条只读 SELECT 原样交给 GraphDB 定义库，把 bindings 原样返回。
  · 不拼 SPARQL、不做多跳、不做意图解析——多跳由 Agent 驱动（每跳一条语句）。
  · 不加工结果：变量名不改、类型不改、空集不报错。

校验（全部在转发之前完成，避免把非法请求打到库上）：
  · 空语句                                   → 400 query_empty
  · 多条语句                                 → 400 query_not_single
  · 首关键字非 SELECT（含 INSERT/DELETE/ASK…）→ 400 query_not_select
  · GraphDB 判语法错                          → 400 query_invalid（透传上游信息）
  · 超时                                      → 504 timeout
  · 库不可达                                  → 503 dependency_unavailable

配置一律走环境变量，便于构造「不可达」类用例（换环境不改代码）：
    PMG_GRAPHDB_DEF   default http://127.0.0.1:7200/repositories/pmg-def
    T1_PORT           default 7301
    PMG_T1_TIMEOUT    default 30（秒）

日志只走 stderr；仅绑 127.0.0.1。
"""

import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DEF_URL = os.environ.get("PMG_GRAPHDB_DEF", "http://127.0.0.1:7200/repositories/pmg-def")
PORT = int(os.environ.get("T1_PORT", "7301"))
TIMEOUT = float(os.environ.get("PMG_T1_TIMEOUT", "30"))
SERVICE = "pmg-t1-context"

# 版本元数据：本工程无 manifest，取 owl:versionInfo 兜底并标注来源（design §6.2）
Q_VERSION = "SELECT ?v WHERE { ?s <http://www.w3.org/2002/07/owl#versionInfo> ?v } LIMIT 1"

PREFIX_DECL = re.compile(
    r"(?is)^\s*(?:PREFIX\s+[A-Za-z_][\w.-]*:\s*<[^>]*>|BASE\s*<[^>]*>)\s*")


def log(msg):
    sys.stderr.write("[t1] %s\n" % msg)
    sys.stderr.flush()


# ---------------- 语句结构分析（不解析 SPARQL 语法，只分句 + 判首词） ----------------

def _blank(s):
    """清空注释、抹掉字符串与 IRI 的内容，保留分隔符。

    目的：后续按 ';' 分句、按 '{' '}' 计深度时，不会误判注释里的分号、
    字面量里的分号（如 separator=";"）与 IRI 里的井号。
    """
    out = []
    i, n = 0, len(s)
    while i < n:
        c = s[i]
        if c == "#":                                    # 注释到行尾
            j = s.find("\n", i)
            if j < 0:
                break
            i = j
            continue
        if s[i:i + 3] in ('"""', "'''"):                # 三引号字面量
            q = s[i:i + 3]
            j = s.find(q, i + 3)
            j = n if j < 0 else j + 3
            out.append(q + " " * max(0, j - i - 6) + q)
            i = j
            continue
        if c in ('"', "'"):                             # 单行字面量
            j = i + 1
            while j < n:
                if s[j] == "\\":
                    j += 2
                    continue
                if s[j] == c:
                    break
                j += 1
            out.append(c + " " * max(0, j - i - 1) + c)
            i = j + 1
            continue
        if c == "<" and i + 1 < n and s[i + 1] not in ("=", " "):
            j = s.find(">", i + 1)
            if j > 0 and "\n" not in s[i:j]:            # IRI
                out.append("<" + " " * (j - i - 1) + ">")
                i = j + 1
                continue
        out.append(c)
        i += 1
    return "".join(out)


def _statements(blanked):
    """按顶层 ';' 分句（花括号/圆括号内的 ';' 不算分句）。"""
    parts, depth, cur = [], 0, []
    for c in blanked:
        if c in "{(":
            depth += 1
        elif c in "})":
            depth = max(0, depth - 1)
        if c == ";" and depth == 0:
            parts.append("".join(cur))
            cur = []
            continue
        cur.append(c)
    parts.append("".join(cur))
    return [p.strip() for p in parts if p.strip()]


def _first_keyword(stmt):
    s = stmt
    while True:
        m = PREFIX_DECL.match(s)
        if not m:
            break
        s = s[m.end():]
    m = re.match(r"[A-Za-z]+", s)
    return m.group(0).upper() if m else ""


def analyze(sparql):
    """返回 (ok, code, detail)；code 为 None 表示放行。"""
    if not sparql or not str(sparql).strip():
        return False, "query_empty", "sparql 为空"
    stmts = _statements(_blank(str(sparql)))
    if not stmts:
        return False, "query_empty", "sparql 为空（仅注释）"
    if len(stmts) > 1:
        return False, "query_not_single", "检出 %d 条语句，只接受 1 条" % len(stmts)
    kw = _first_keyword(stmts[0])
    if kw != "SELECT":
        return False, "query_not_select", "首关键字为 %s，只接受 SELECT" % (kw or "（空）")
    return True, None, None


# ---------------- GraphDB 访问 ----------------

class UpstreamError(Exception):
    def __init__(self, kind, status=None, detail=""):
        self.kind, self.status, self.detail = kind, status, detail
        super().__init__("%s %s %s" % (kind, status, detail[:200]))


def run_select(query, timeout=None):
    """执行一条 SELECT，返回 bindings 列表。异常统一抛 UpstreamError。"""
    data = urllib.parse.urlencode({"query": query}).encode("utf-8")
    req = urllib.request.Request(DEF_URL, data=data, headers={
        "Accept": "application/sparql-results+json",
        "Content-Type": "application/x-www-form-urlencoded",
    })
    try:
        with urllib.request.urlopen(req, timeout=timeout or TIMEOUT) as r:
            body = json.load(r)
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "ignore")
        # 400 = 语法/语义错（调用方问题）；5xx = 依赖侧问题
        raise UpstreamError("invalid" if e.code == 400 else "upstream", e.code, raw)
    except urllib.error.URLError as e:
        raise UpstreamError("unreachable", None, str(getattr(e, "reason", e)))
    except TimeoutError as e:
        raise UpstreamError("timeout", None, str(e))
    except (OSError, ValueError) as e:            # socket.timeout 在 3.10+ 归 OSError
        raise UpstreamError("timeout", None, str(e))
    return body.get("results", {}).get("bindings", []) or []


def version_info():
    """返回 (version, source)。无 manifest 时取 owl:versionInfo 并标注为兜底。"""
    try:
        rows = run_select(Q_VERSION, timeout=min(TIMEOUT, 10))
    except UpstreamError:
        return None, "unavailable"
    if rows and rows[0].get("v"):
        return rows[0]["v"]["value"], "owl:versionInfo(fallback)"
    return None, "missing"


# ---------------- HTTP ----------------

class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "T1Context/1.0"

    def log_message(self, fmt, *args):        # 关掉默认访问日志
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
        try:
            v = json.loads(raw.decode("utf-8"))
        except ValueError:
            raise ValueError("请求体不是合法 JSON")
        return v if isinstance(v, dict) else {}

    # ---- GET ----
    def do_GET(self):
        try:
            self._get()
        except Exception as e:                       # 兜底：结构化 500，不断连接
            import traceback
            traceback.print_exc()
            self._send(500, {"status": "error", "code": "internal_error", "detail": str(e)[:200]})

    def _get(self):
        path = urllib.parse.urlparse(self.path).path
        if path == "/health":
            t0 = time.time()
            ver, src = version_info()
            reachable = src != "unavailable"
            return self._send(200, {
                "ok": reachable,
                "service": SERVICE,
                "repository": DEF_URL,
                "reachable": reachable,
                "version": ver,
                "versionSource": src,
                "note": None if src != "owl:versionInfo(fallback)"
                        else "无 manifest 元数据，版本取自本体 owl:versionInfo",
                "elapsedMs": int((time.time() - t0) * 1000),
            })
        return self._send(404, {"status": "rejected", "code": "not_found"})

    # ---- POST ----
    def do_POST(self):
        try:
            self._post()
        except ValueError as e:
            self._send(400, {"status": "rejected", "code": "bad_request", "detail": str(e)[:200]})
        except Exception as e:
            import traceback
            traceback.print_exc()
            self._send(500, {"status": "error", "code": "internal_error", "detail": str(e)[:200]})

    def _post(self):
        path = urllib.parse.urlparse(self.path).path
        if path != "/context":
            return self._send(404, {"status": "rejected", "code": "not_found"})

        body = self._body()
        q = body.get("sparql")
        ok, code, detail = analyze(q)
        if not ok:
            log("reject %s: %s" % (code, detail))
            return self._send(400, {"status": "rejected", "code": code, "detail": detail})

        t0 = time.time()
        try:
            bindings = run_select(q)
        except UpstreamError as e:
            elapsed = int((time.time() - t0) * 1000)
            if e.kind == "timeout":
                log("timeout after %dms" % elapsed)
                return self._send(504, {"status": "error", "code": "timeout",
                                        "detail": "定义库超时（%ss）" % TIMEOUT,
                                        "elapsedMs": elapsed})
            if e.kind == "unreachable":
                log("unreachable: %s" % e.detail)
                return self._send(503, {"status": "error", "code": "dependency_unavailable",
                                        "detail": "定义库不可达: %s" % e.detail[:160],
                                        "repository": DEF_URL})
            if e.kind == "invalid":
                log("invalid query: %s" % e.detail[:120])
                return self._send(400, {"status": "rejected", "code": "query_invalid",
                                        "detail": e.detail[-400:],
                                        "upstreamStatus": e.status})
            log("upstream %s: %s" % (e.status, e.detail[:120]))
            return self._send(502, {"status": "error", "code": "rewrite_unavailable",
                                    "detail": "定义库执行失败（HTTP %s）" % e.status,
                                    "upstreamStatus": e.status})

        elapsed = int((time.time() - t0) * 1000)
        return self._send(200, {"bindings": bindings, "rowCount": len(bindings),
                                "elapsedMs": elapsed})


def main():
    log("started service=%s port=%d repo=%s timeout=%ss" % (SERVICE, PORT, DEF_URL, TIMEOUT))
    ThreadingHTTPServer(("127.0.0.1", PORT), H).serve_forever()


if __name__ == "__main__":
    main()
