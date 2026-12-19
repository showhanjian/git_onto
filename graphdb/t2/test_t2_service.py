# -*- coding: utf-8 -*-
"""T2 实例查询服务用例：7 个场景，对应 tasks.md T2 完成标准

覆盖：
  T2.1 健康检查（服务名 / 虚拟库 / 可达性 / 可查角色）
  T2.2 授权角色有结果且带登记号（role-A）
  T2.3 无权角色 403 no_permission，且审计跟踪行 +1（拒绝也留痕）
  T2.4 写语句 400 query_not_select（语句安全闸门拦截，result 照写）
  T2.5 未写上限自动补（rowCount ≤ 上限）
  T2.6 不可下推构造 502 rewrite_unavailable
  T2.7 虚拟库不可达 503 dependency_unavailable

用法（服务未起时脚本自动拉起临时实例，退出时回收）：
    python graphdb/t2/test_t2_service.py
"""

import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
PY = sys.executable
PORT = int(os.environ.get("T2_PORT", "7302"))
BASE = os.environ.get("T2_BASE", "http://127.0.0.1:%d" % PORT)
DEAD_PORT = int(os.environ.get("T2_DEAD_PORT", "7393"))
DEAD_VKG = "http://127.0.0.1:7297/repositories/pmg-vkg"

PASS, FAIL = [], []
SPAWNED = []

TOKEN_A = "jti-owner01-a1b2c3"        # role-A
TOKEN_SYS = "jti-system01-test"       # role-system：本体 A-14 未许可


def call(base, path, body=None, timeout=90):
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(base + path, data=data,
                                 method="POST" if data else "GET",
                                 headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, json.loads(r.read())
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw.decode("utf-8", "ignore")[:300]}
    except urllib.error.URLError as e:
        return 0, {"error": str(e)}


def case(name, fn):
    try:
        fn()
        PASS.append(name)
        print("  PASS  " + name)
    except AssertionError as e:
        FAIL.append(name)
        print("  FAIL  " + name + "   <- " + str(e))
    except Exception as e:
        FAIL.append(name)
        print("  FAIL  " + name + "   <- %s: %s" % (type(e).__name__, e))


def wait_up(base, seconds=25):
    for _ in range(seconds * 2):
        st, _b = call(base, "/health", timeout=3)
        if st == 200:
            return True
        time.sleep(0.5)
    return False


def spawn(port, vkg, timeout_sec=None):
    env = dict(os.environ, T2_PORT=str(port), PMG_GRAPHDB_VKG=vkg)
    if timeout_sec:
        env["PMG_T2_TIMEOUT"] = str(timeout_sec)
    p = subprocess.Popen([PY, os.path.join(HERE, "t2_service.py")], env=env,
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    SPAWNED.append(p)
    return p


def cleanup():
    for p in SPAWNED:
        if p.poll() is None:
            p.terminate()
            try:
                p.wait(timeout=5)
            except subprocess.TimeoutExpired:
                p.kill()


def audit_row(reg_no):
    """按登记号查 result 行（用来证明「拒绝也留痕」）"""
    p = subprocess.run(["docker", "exec", "-i", "pmg-mysql", "mariadb", "-uroot", "-ppmg123",
                        "-D", "pmg_audit", "-N", "-B"], input=(
        "SELECT event_type,decision,http_status,deny_reason FROM t_query_log "
        "WHERE request_id='%s' ORDER BY seq;" % reg_no),
        capture_output=True, text=True, encoding="utf-8")
    return [l.split("\t") for l in (p.stdout or "").strip().splitlines() if l]


def audit_count(user_id):
    """审计跟踪行计数：查 t_query_log 的 result 行（root 只读，用例自身不改表）"""
    p = subprocess.run(["docker", "exec", "-i", "pmg-mysql", "mariadb", "-uroot", "-ppmg123",
                        "-D", "pmg_audit", "-N", "-B"], input=(
        "SELECT COUNT(*) FROM t_query_log WHERE user_id='%s' AND event_type='result';" % user_id),
        capture_output=True, text=True, encoding="utf-8")
    out = (p.stdout or "").strip()
    return int(out) if out else -1


# ---------------- 场景 ----------------

def t2_1():
    st, b = call(BASE, "/health")
    assert st == 200, "状态码 %s" % st
    assert b.get("service") == "pmg-t2-instances", "service=%r" % b.get("service")
    assert b.get("reachable") is True, "reachable=%r" % b.get("reachable")
    roles = b.get("queryRoles") or []
    assert set(roles) >= {"role-A", "role-B", "role-C"}, "queryRoles=%r" % roles
    assert b.get("ontologyVersion"), "本体版本为空"


def t2_2():
    q = ("SELECT (COUNT(*) AS ?c) WHERE { ?s a <http://example.org/pmg#Project> }")
    # 期望值动态读库（项目行数随演示/重置变化，写死会漂移）
    p = subprocess.run(["docker", "exec", "-i", "pmg-mysql", "mariadb", "-uroot", "-ppmg123",
                        "-D", "pmg", "-N", "-B"], input="SELECT COUNT(*) FROM t_project;",
                       capture_output=True, text=True, encoding="utf-8")
    expect_n = (p.stdout or "").strip().split("\n")[0].strip()
    st, b = call(BASE, "/instances", {"sparql": q, "operatorId": "u-owner01", "tokenJti": TOKEN_A})
    assert st == 200, "状态码 %s body=%s" % (st, json.dumps(b, ensure_ascii=False)[:300])
    assert len(b.get("regNo") or "") == 26, "regNo=%r" % b.get("regNo")
    assert b.get("rowCount") == 1, "rowCount=%r" % b.get("rowCount")
    assert b["rows"][0].get("c") == expect_n, "计数=%r 期望=%r" % (b["rows"][0].get("c"), expect_n)
    assert isinstance(b.get("elapsedMs"), int), "elapsedMs 类型错"


def t2_3():
    before = audit_count("u-system01")
    st, b = call(BASE, "/instances",
                 {"sparql": "SELECT ?s WHERE { ?s a <http://example.org/pmg#Project> } LIMIT 1",
                  "operatorId": "u-system01", "tokenJti": TOKEN_SYS})
    after = audit_count("u-system01")
    assert st == 403, "状态码 %s" % st
    assert b.get("code") == "no_permission", "code=%r" % b.get("code")
    assert after == before + 1, "审计跟踪行 %s → %s（拒绝也要留痕）" % (before, after)


def t2_4():
    st, b = call(BASE, "/instances",
                 {"sparql": 'INSERT DATA { <http://example.org/x> <http://example.org/y> "1" }',
                  "operatorId": "u-owner01", "tokenJti": TOKEN_A})
    assert st == 400, "状态码 %s" % st
    assert b.get("code") == "query_not_select", "code=%r" % b.get("code")
    assert b.get("regNo"), "拒绝也应带 regNo"


def t2_5():
    q = "SELECT ?s ?p ?o WHERE { ?s ?p ?o }"
    st, b = call(BASE, "/instances", {"sparql": q, "operatorId": "u-owner01", "tokenJti": TOKEN_A})
    assert st == 200, "状态码 %s body=%s" % (st, json.dumps(b, ensure_ascii=False)[:200])
    assert b.get("rowCount") == 200, "自动补上限后应为 200，实际 %r" % b.get("rowCount")


def t2_6():
    q = ("SELECT ?s WHERE { SERVICE <http://127.0.0.1:7200/repositories/pmg-def> "
         "{ ?s ?p ?o } } LIMIT 1")
    st, b = call(BASE, "/instances", {"sparql": q, "operatorId": "u-owner01", "tokenJti": TOKEN_A})
    assert st == 502, "状态码 %s body=%s" % (st, json.dumps(b, ensure_ascii=False)[:200])
    assert b.get("code") == "rewrite_unavailable", "code=%r" % b.get("code")
    rows = audit_row(b.get("regNo") or "")
    assert [r[0] for r in rows] == ["result"], "审计跟踪应为单条 result 行: %r" % rows
    assert rows[0][1] == "deny" and rows[0][2] == "502", "result 行=%r" % rows[0]


def t2_7():
    base = "http://127.0.0.1:%d" % DEAD_PORT
    if not wait_up(base, seconds=1):
        spawn(DEAD_PORT, DEAD_VKG, timeout_sec=10)
        assert wait_up(base, seconds=20), "不可达实例未起来（端口 %d）" % DEAD_PORT
    st, b = call(base, "/instances",
                 {"sparql": "SELECT ?s WHERE { ?s ?p ?o } LIMIT 1",
                  "operatorId": "u-owner01", "tokenJti": TOKEN_A}, timeout=60)
    assert st == 503, "状态码 %s body=%s" % (st, json.dumps(b, ensure_ascii=False)[:200])
    assert b.get("code") == "dependency_unavailable", "code=%r" % b.get("code")


def main():
    if not wait_up(BASE, seconds=1):
        print("[setup] 本机 %d 未监听，自动拉起临时实例" % PORT)
        spawn(PORT, os.environ.get("PMG_GRAPHDB_VKG", "http://127.0.0.1:7200/repositories/pmg-vkg"))
        if not wait_up(BASE, seconds=25):
            print("[setup] 服务未能启动，终止")
            return 2

    print("T2 实例查询服务用例（base=%s）" % BASE)
    case("T2.1 健康检查：服务名 / 虚拟库 / 可查角色", t2_1)
    case("T2.2 授权角色有结果且带登记号（role-A）", t2_2)
    case("T2.3 无权角色 403 no_permission，审计跟踪行 +1", t2_3)
    case("T2.4 写语句 400 query_not_select", t2_4)
    case("T2.5 未写上限自动补（rowCount=200）", t2_5)
    case("T2.6 不可下推构造 502 rewrite_unavailable", t2_6)
    case("T2.7 虚拟库不可达 503 dependency_unavailable", t2_7)
    print("结果：%d PASS / %d FAIL" % (len(PASS), len(FAIL)))
    return 0 if not FAIL else 1


if __name__ == "__main__":
    try:
        code = main()
    finally:
        cleanup()
    sys.exit(code)
