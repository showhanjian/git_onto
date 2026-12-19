#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""T2 闸门 v3 验收用例：输入即 SPARQL，两道闸门（G1 角色准入 / G2 语句安全）+ 审计跟踪
覆盖：授权内查询、角色拒绝、伪造令牌、登记时序、只读账号、审计不可改、链校验、
     审计员通道、范围开关 fail-closed、写语句与自动 LIMIT、篡改定位、绕过路径
"""
import json
import subprocess
import sys
import urllib.parse
import urllib.request

import t2_gate as g

W = 78


def ex(name, **kw):
    """取示例查询并在本地替换占位符——示例库不是闸门，闸门只收 SPARQL 文本"""
    q = g.TPL["examples"][name]["sparql"]
    kw.setdefault("limit", 200)
    for k, v in kw.items():
        q = q.replace("{{%s}}" % k, str(v))
    return q


def sql_root(db, stmt):
    """root 通道，仅用于演示/验证，不进入闸门链路"""
    p = subprocess.run(
        ["docker", "exec", "-i", "pmg-mysql", "mariadb", "-uroot", "-ppmg123",
         "--default-character-set=utf8mb4", "-N", "-B", "-D", db],
        input=stmt, capture_output=True, text=True, encoding="utf-8")
    return p.stdout, p.stderr


def title(s):
    print("\n" + "=" * W)
    print(s)
    print("=" * W)


def show(r, keys=("http_status", "decision", "reason", "reg_no")):
    print("  " + " | ".join("%s=%s" % (k, r.get(k)) for k in keys))
    print("  rows=%d audit_seq=%s" % (len(r.get("rows") or []), r.get("audit_seq")))


results = []


def rec(case, ok, detail):
    results.append((case, ok, detail))
    print("  -> %s  %s" % ("PASS" if ok else "FAIL", detail))


# ---------------------------------------------------------------- C1 role-A
title("C1 项目负责人（role-A）查询：签约金额超 100 万")
r = g.query("u-owner01", "jti-owner01-a1b2c3",
            ex("E01_amount_threshold", threshold=1000000),
            "签约金额超过100万的项目有哪些")
show(r)
for row in r["rows"]:
    print("     %s %12s %s" % (row["code"], row["amt"], row["name"]))
rec("C1", r["http_status"] == 200 and r["decision"] == "allow" and len(r["rows"]) == 2,
    "命中 2 个项目，均超 100 万；reg_no=%s" % r["reg_no"])

# ---------------------------------------------------------------- C2 role-B
title("C2 管理者（role-B）查询：单项目详情")
r = g.query("u-manager01", "jti-mgr01-d4e5f6",
            ex("E02_project_detail", project_code="260385-6"),
            "260385-6 这个项目情况如何")
show(r)
for row in r["rows"]:
    print("     %s %s 跟踪=%s" % (row["code"], row["amt"], (row.get("track") or "")[:24]))
rec("C2", r["http_status"] == 200 and len(r["rows"]) == 1,
    "返回 1 行，含签约跟踪与验收/尾款状态")

# ---------------------------------------------------------------- C3 非许可角色被拒
title("C3 角色准入：非许可角色（role-system 系统账号）发起业务查询")
# 身份统一后：出纳并入 role-C（本体 A-14 允许查询），被拒样本改用 role-system
r = g.query("u-system01", "jti-system01-test",
            ex("E01_amount_threshold", threshold=0), "我想看所有项目的金额")
show(r)
rec("C3", r["http_status"] == 403 and r["reason"].startswith(("role_unknown", "role_not_permitted")),
    "%s，登记仍已写入" % r["reason"])

# ---------------------------------------------------------------- C4 未认证
title("C4 未认证：伪造 token_jti")
r = g.query("u-owner01", "jti-forged-000",
            ex("E01_amount_threshold", threshold=0), "越权尝试")
show(r)
rec("C4", r["http_status"] == 401 and r["decision"] == "deny",
    "401，审计跟踪 result 行留痕")

# ---------------------------------------------------------------- C5 审计跟踪
title("C5 审计跟踪：拒绝请求仅 1 条 result 行（无事前登记行），decision=deny")
regs, _ = g.sql("audit", "SELECT seq,event_type,decision,template_id FROM t_query_log "
                         "WHERE request_id='%s' ORDER BY seq;" % r["reg_no"])
print("  reg_no=%s 记录=%s" % (r["reg_no"], regs))
ok_reg = (len(regs) == 1 and regs[0][1] == "result" and regs[0][2] == "deny"
          and regs[0][3] == "RAW_SPARQL")
rec("C5", ok_reg, "仅 result(seq=%s, decision=deny, 标 RAW_SPARQL)，无 register 行"
    % (regs[0][0] if regs else "?"))

# ---------------------------------------------------------------- C6 只读账号
title("C6 业务库只读：pmg_ro 尝试改业务数据")
_, err = g.sql("ro", "UPDATE pmg.t_project SET project_name='X' WHERE project_code='260385-6';")
print("  stderr=%s" % (err or "").strip().splitlines()[-1][:120])
rec("C6", err is not None and "DENIED" in err.upper(), "ERROR 1142：只读账号无法写业务表")

# ---------------------------------------------------------------- C7 审计不可改
title("C7 审计不可改：root 尝试 UPDATE / DELETE 审计行")
_, err_u = sql_root("pmg_audit", "UPDATE t_query_log SET intent_text='tampered' WHERE seq=1;")
_, err_d = sql_root("pmg_audit", "DELETE FROM t_query_log WHERE seq=1;")
print("  UPDATE stderr=%s" % (err_u or "").strip().splitlines()[-1][:140])
print("  DELETE stderr=%s" % (err_d or "").strip().splitlines()[-1][:140])
rec("C7", "AUDIT_APPEND_ONLY" in (err_u + err_d),
    "触发器拒绝，连 root 也改不了已写入的审计行")


# ---------------------------------------------------------------- 链校验
def verify(table="t_query_log"):
    stmt = """
SELECT seq,
       (row_hash = SHA2(CONCAT_WS('|', prev_hash, event_type, request_id, user_id, role,
          COALESCE(template_id,''), COALESCE(CAST(slots_json AS CHAR),''), COALESCE(sparql_final,''),
          COALESCE(decision,''), COALESCE(row_count,''),
          DATE_FORMAT(created_at,'%%Y-%%m-%%d %%H:%%i:%%s.%%f')),256)) AS hash_ok,
       (prev_hash = COALESCE(LAG(row_hash) OVER (ORDER BY seq), REPEAT('0',64))) AS link_ok
FROM %s ORDER BY seq;""" % table
    rows, err = g.sql("audit", stmt)
    if err:
        return None, err
    bad = [r for r in rows if r[1] != "1" or r[2] != "1"]
    return (len(rows), len(bad), bad[:3]), None


title("C8 哈希链自校验：逐行复算 + 前后链接")
out, err = verify()
print("  行数=%s 异常行=%s" % (out[0], out[1]) if out else "  err=%s" % err)
rec("C8", bool(out) and out[1] == 0, "共 %d 行全部通过" % (out[0] if out else 0))

# ---------------------------------------------------------------- C9 审计员通道
title("C9 审计通道：现役角色走审计通道应被拒（审计员角色已随身份统一下线）")
# 本体只有 role-A / role-B / role-C / role-system 四个角色，审计员不在其中；
# 留痕改由审计库只读账号直查（C7 不可改 / C8 哈希链自校验已覆盖）
r = g.audit_lookup("u-manager01", "jti-mgr01-d4e5f6", limit=5)
print("  status=%s reason=%s" % (r["http_status"], r["reason"]))
rec("C9", r["http_status"] == 403 and r["reason"].startswith("audit_not_permitted"),
    "管理者走审计通道被拒：%s" % r["reason"])
r2 = g.audit_lookup("u-owner01", "jti-owner01-a1b2c3", limit=5)
rec("C9b", r2["http_status"] == 403, "项目负责人走审计通道被拒：%s" % r2["reason"])

# ---------------------------------------------------------------- C10 范围开关
title("C10 范围开关：自由 SPARQL 无法注入行级范围，打开即 fail-closed")
sql_root("pmg_gov", "UPDATE t_gate_config SET cfg_value='on' WHERE cfg_key='scope_mode';")
r3 = g.query("u-owner01", "jti-owner01-a1b2c3",
             ex("E01_amount_threshold", threshold=0), "范围开启后查询")
sql_root("pmg_gov", "UPDATE t_gate_config SET cfg_value='off' WHERE cfg_key='scope_mode';")
print("  status=%s reason=%s" % (r3["http_status"], r3["reason"]))
rec("C10", r3["http_status"] == 403 and r3["reason"] == "scope_unsupported:free_sparql",
    "开关打开即拒绝，不静默放行；默认 off，全量可见 + 留痕")

# ---------------------------------------------------------------- C11 写语句
title("C11 语句安全闸门（G2）：SPARQL 更新语句被拒")
r4 = g.query("u-owner01", "jti-owner01-a1b2c3",
             "DELETE WHERE { ?s ?p ?o }", "删除所有三元组")
print("  status=%s reason=%s" % (r4["http_status"], r4["reason"]))
rec("C11", r4["http_status"] == 400 and r4["reason"] == "sparql_not_read_only",
    "400，且审计跟踪 result 行已留痕")

# ---------------------------------------------------------------- C12 自动 LIMIT
title("C12 自动上限：查询未写 LIMIT 时补默认值")
r5 = g.query("u-owner01", "jti-owner01-a1b2c3",
             "PREFIX : <http://example.org/pmg#>\nSELECT ?code WHERE { "
             "?p a :Project ; :projectCode ?code }", "不限行的查询")
tail = (r5.get("sparql") or "").strip().splitlines()[-1]
print("  返回 %d 行，实际末尾=%s" % (len(r5["rows"]), tail))
rec("C12", len(r5["rows"]) > 0 and tail.upper().startswith("LIMIT 200"),
    "自动补 LIMIT 200，避免全量拉取")

# ---------------------------------------------------------------- C13 篡改演示
title("C13 篡改检测：副本表改一行，校验应报警")
sql_root("pmg_audit", "DROP TABLE IF EXISTS t_query_log_demo;")
sql_root("pmg_audit", "CREATE TABLE t_query_log_demo AS SELECT * FROM t_query_log;")
sql_root("pmg_audit", "ALTER TABLE t_query_log_demo ADD PRIMARY KEY (seq);")
sql_root("pmg_audit", "UPDATE t_query_log_demo SET sparql_final='PREFIX : <x> SELECT * WHERE {?s ?p ?o}' WHERE seq=2;")
out2, err2 = verify("t_query_log_demo")
print("  行数=%s 异常行=%s" % (out2[0], out2[1]) if out2 else "  err=%s" % err2)
rec("C13", bool(out2) and out2[1] >= 1, "改一行即 hash_ok=0，断点可定位")

# ---------------------------------------------------------------- C14 绕过
title("C14 绕过路径：直连 GraphDB 7200，不经任何闸门")
url = ("http://localhost:7200/repositories/pmg-vkg?" +
       urllib.parse.urlencode({"query": "SELECT (COUNT(*) AS ?n) WHERE { ?s a <http://example.org/pmg#Project> }"}))
req = urllib.request.Request(url, headers={"Accept": "application/sparql-results+json"})
with urllib.request.urlopen(req, timeout=30) as resp:
    n = json.loads(resp.read())["results"]["bindings"][0]["n"]["value"]
print("  匿名请求返回 Project 实例数=%s（无令牌、无留痕）" % n)
out3, _ = sql_root("pmg", "SELECT COUNT(*) FROM t_project;")
expect_n = (out3 or "").strip().split("\n")[0].strip()
rec("C14", n == expect_n, "GraphDB 免费版无 RBAC，7200 绑定 0.0.0.0 —— 必须网络隔离")

# ---------------------------------------------------------------- 汇总
title("汇总")
for c, ok, d in results:
    print("  %-4s %-4s %s" % (c, "PASS" if ok else "FAIL", d))
print("\n  通过 %d / %d" % (sum(1 for _, ok, _ in results if ok), len(results)))
sys.exit(0 if all(ok for _, ok, _ in results) else 1)
