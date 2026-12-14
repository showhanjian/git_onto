# -*- coding: utf-8 -*-
"""T1 服务用例：语义供给（:7301）——6 个场景，对应 tasks.md T1 完成标准

覆盖：
  T1.1 健康检查（服务名 / 版本 / 可达性）
  T1.2 单条只读查询有结果（签约流程 → 4 行，含 A-0x 动作标识）
  T1.3 空结果（200 + rowCount 0，不算错误）
  T1.4 非 SELECT（INSERT / CONSTRUCT / DELETE / ASK → 400 query_not_select）
  T1.5 多条语句（400 query_not_single；含正向对照：单条内分号不得误判）
  T1.6 定义库不可达（503 dependency_unavailable；健康报 reachable=false）

用法（服务未起时脚本会自动拉起一个临时实例，退出时回收）：
    python graphdb/t1/test_t1_service.py
"""

import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
PY = sys.executable
PORT = int(os.environ.get("T1_PORT", "7301"))
BASE = os.environ.get("T1_BASE", "http://127.0.0.1:%d" % PORT)

# 不可达用例：另起实例，指向一个没人监听的端口
DEAD_PORT = int(os.environ.get("T1_DEAD_PORT", "7391"))
DEAD_REPO = "http://127.0.0.1:7299/repositories/pmg-def"

PASS, FAIL = [], []
SPAWNED = []


def call(base, path, body=None, timeout=40):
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
    """一个场景 = 一行 PASS/FAIL；内部断言失败时打印具体差异。"""
    try:
        fn()
        PASS.append(name)
        print("  PASS  " + name)
    except AssertionError as e:
        FAIL.append(name)
        print("  FAIL  " + name + "   <- " + str(e))
    except Exception as e:                                 # 连接层异常也算该场景失败
        FAIL.append(name)
        print("  FAIL  " + name + "   <- %s: %s" % (type(e).__name__, e))


def wait_up(base, seconds=25):
    for _ in range(seconds * 2):
        st, _b = call(base, "/health", timeout=3)
        if st == 200:
            return True
        time.sleep(0.5)
    return False


def spawn(port, repo, timeout=None):
    env = dict(os.environ)
    env["T1_PORT"] = str(port)
    env["PMG_GRAPHDB_DEF"] = repo
    if timeout:
        env["PMG_T1_TIMEOUT"] = str(timeout)
    p = subprocess.Popen([PY, os.path.join(HERE, "t1_service.py")], env=env,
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


SIGN_FLOW_RQ = os.path.join(ROOT, "graphdb", "queries", "t1-sign-flow-full.rq")


def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


# ---------------- 场景 ----------------

def t1_1():
    st, b = call(BASE, "/health")
    assert st == 200, "状态码 %s" % st
    assert b.get("service") == "pmg-t1-context", "service=%r" % b.get("service")
    assert b.get("reachable") is True, "reachable=%r" % b.get("reachable")
    assert b.get("ok") is True, "ok=%r" % b.get("ok")
    assert b.get("version"), "版本为空"
    assert "fallback" in str(b.get("versionSource")), "版本来源未标注兜底: %r" % b.get("versionSource")


def t1_2():
    q = read(SIGN_FLOW_RQ)
    st, b = call(BASE, "/context", {"sparql": q})
    assert st == 200, "状态码 %s，body=%s" % (st, json.dumps(b, ensure_ascii=False)[:300])
    assert b.get("rowCount") == 4, "rowCount=%r" % b.get("rowCount")
    assert len(b.get("bindings") or []) == 4, "bindings 长度不符"
    joined = json.dumps(b["bindings"], ensure_ascii=False)
    assert "A-0" in joined, "结果不含 A-0 前缀的动作标识"
    assert isinstance(b.get("elapsedMs"), int), "elapsedMs 类型 %r" % type(b.get("elapsedMs"))


def t1_3():
    q = ("SELECT ?s WHERE { ?s a <http://example.org/pmg#NoSuchClass> } LIMIT 5")
    st, b = call(BASE, "/context", {"sparql": q})
    assert st == 200, "状态码 %s（空结果不应报错）" % st
    assert b.get("rowCount") == 0, "rowCount=%r" % b.get("rowCount")
    assert b.get("bindings") == [], "bindings 应为空数组"


def t1_4():
    bad = {
        "INSERT": 'INSERT DATA { <http://example.org/x> <http://example.org/y> "1" }',
        "CONSTRUCT": "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o } LIMIT 1",
        "DELETE": "DELETE WHERE { ?s ?p ?o }",
        "ASK": "ASK { ?s ?p ?o }",
    }
    for name, q in bad.items():
        st, b = call(BASE, "/context", {"sparql": q})
        assert st == 400, "%s 状态码 %s" % (name, st)
        assert b.get("code") == "query_not_select", "%s code=%r" % (name, b.get("code"))


def t1_5():
    two = ("SELECT ?s WHERE { ?s ?p ?o } LIMIT 1 ;\n"
           "SELECT ?p WHERE { ?s ?p ?o } LIMIT 1")
    st, b = call(BASE, "/context", {"sparql": two})
    assert st == 400, "两条语句状态码 %s" % st
    assert b.get("code") == "query_not_single", "code=%r" % b.get("code")

    # 正向对照：分号出现在三元组谓宾分隔、字符串字面量、IRI 中，不得被误判为多条
    one = ('PREFIX pm: <http://example.org/pmg#>\n'
           'SELECT ?a ?x WHERE { pm:A-01 <http://example.org/pmg#guardedBy> ?g ; '
           '<http://example.org/pmg#hasParameter> ?x . '
           'BIND("a;b" AS ?dummy) FILTER(?x != "") } LIMIT 3')
    st, b = call(BASE, "/context", {"sparql": one})
    assert st == 200, "单条含分号被误判，状态码 %s code=%r" % (st, b.get("code"))


def t1_6():
    base = "http://127.0.0.1:%d" % DEAD_PORT
    if not wait_up(base, seconds=1):
        spawn(DEAD_PORT, DEAD_REPO, timeout=10)
        assert wait_up(base, seconds=20), "不可达实例未起来（端口 %d）" % DEAD_PORT

    st, b = call(base, "/context", {"sparql": "SELECT ?s WHERE { ?s ?p ?o } LIMIT 1"}, timeout=20)
    assert st == 503, "/context 状态码 %s" % st
    assert b.get("code") == "dependency_unavailable", "code=%r" % b.get("code")

    st, h = call(base, "/health", timeout=20)
    assert st == 200, "/health 状态码 %s" % st
    assert h.get("reachable") is False, "reachable=%r" % h.get("reachable")
    assert h.get("ok") is False, "ok=%r" % h.get("ok")


def main():
    if not wait_up(BASE, seconds=1):
        print("[setup] 本机 %d 未监听，自动拉起临时实例" % PORT)
        spawn(PORT, os.environ.get("PMG_GRAPHDB_DEF",
                                   "http://127.0.0.1:7200/repositories/pmg-def"))
        if not wait_up(BASE, seconds=25):
            print("[setup] 服务未能启动，终止")
            return 2

    print("T1 语义供给服务用例（base=%s）" % BASE)
    case("T1.1 健康检查：服务名 / 版本 / 可达性", t1_1)
    case("T1.2 单条只读查询有结果：签约流程 4 行且含 A-0x", t1_2)
    case("T1.3 空结果：200 + rowCount 0", t1_3)
    case("T1.4 非 SELECT：INSERT/CONSTRUCT/DELETE/ASK → 400 query_not_select", t1_4)
    case("T1.5 多条语句：400 query_not_single（含单条分号正向对照）", t1_5)
    case("T1.6 定义库不可达：503 dependency_unavailable", t1_6)
    print("结果：%d PASS / %d FAIL" % (len(PASS), len(FAIL)))
    return 0 if not FAIL else 1


if __name__ == "__main__":
    try:
        code = main()
    finally:
        cleanup()
    sys.exit(code)
