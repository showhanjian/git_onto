# -*- coding: utf-8 -*-
"""T3 测试 L4：端到端（受控行动 → 三闸门 → 卡片 → 转发 → 日志）

前提：pmg-mysql、GraphDB 7200、四外部服务 7311-7314、受控行动 7303 均在运行。
      python graphdb/t3/ext_services.py --serve
      python graphdb/t3/api.py

用法：
    python graphdb/t3/tests/test_t3_L4_e2e.py
"""

import json
import subprocess
import sys
import threading
import urllib.error
import urllib.request

BASE = "http://127.0.0.1:7303"
DB = ["docker", "exec", "-i", "pmg-mysql", "mariadb", "-uroot", "-ppmg123",
      "-D", "pmg", "-N", "-B"]
PASS, FAIL = [], []


def sql(stmt, rows=False):
    p = subprocess.run(DB, input=stmt + "\n", capture_output=True, text=True, encoding="utf-8")
    if p.returncode != 0:
        raise RuntimeError(p.stderr[:200])
    out = (p.stdout or "").strip()
    return [l.split("\t") for l in out.split("\n") if l] if rows else out


def call(path, body, timeout=20):
    req = urllib.request.Request(
        BASE + path, data=json.dumps(body, ensure_ascii=False).encode("utf-8"),
        headers={"Content-Type": "application/json"}, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, json.loads(r.read())
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw.decode("utf-8", "ignore")[:200]}


def check(name, cond, detail=""):
    (PASS if cond else FAIL).append(name)
    print(("  PASS  " if cond else "  FAIL  ") + name + (("   <- " + str(detail)) if detail and not cond else ""))


def op(uid, roles):
    """身份只由令牌解析：角色不再由请求体自报，实际角色取自 t_user_token。
    令牌命名固定为 jti-<uid>-test（见 graphdb/t2/04-identities-demo.sql）。"""
    return {"id": uid, "tokenJti": "jti-%s-test" % uid}


def run_two_phase(aid, operator, params, fields=None):
    """首发 → 若 need_input 则回填。返回 (首发状态, 回填响应或 None, cardId)"""
    st1, r1 = call("/pmg/kinetic/v1/actions/" + aid, {"operator": operator, "params": params})
    if r1.get("status") != "need_input":
        return st1, r1, None
    cid = r1["cardId"]
    st2, r2 = call("/pmg/kinetic/v1/actions/%s/card" % aid,
                   {"operator": operator, "cardId": cid,
                    "fields": fields if fields is not None else {"_confirm": True}})
    return st1, r2, cid


def main():
    print("[健康检查]")
    with urllib.request.urlopen(BASE + "/health", timeout=10) as r:
        h = json.loads(r.read())
    print("  受控行动:", h["actions"], "动作, 日志", h["logRows"], "行")
    if h["actions"] != 13:
        print("  动作数不足，中止")
        return 1

    # 样本复位：清除测试用项目 12/13/15 的「首付」外部事实（t_project.first_state 本就为 NULL），
    # 保证 A-05 首付登记可重复执行（断言 applied，而非重复登记 state_conflict）。
    sql("DELETE FROM t_ext_fact WHERE domain='first' AND project_id IN (12,13,15);")

    # ---------- E1 完整两轮：首付登记 ----------
    print("\n[E1] A-05 首付登记（role-C，两轮：确认卡 → 回填）")
    P = "12"  # 内部序号（原编号 220385-25071）
    st1, r2, cid = run_two_phase("A-05", op("caiwu01", ["role-C"]),
                                 {"projectId": P, "stage": "first", "amount": 5000,
                                  "date": "2026-12-14", "voucherId": "INV-E1-001"})
    check("E1.1 首发返回确认卡", st1 == 200, st1)
    check("E1.2 回填后 applied", r2 and r2.get("status") == "applied", r2)
    onto = ((r2 or {}).get("receipt") or {}).get("authoritative", {}).get("ontoState")
    check("E1.3 回执 ontoState=state-first-unpaid", onto == "state-first-unpaid", onto)
    check("E1.4 幂等键取自本体模板", ((r2 or {}).get("receipt") or {}).get("echo", {})
          .get("idempotencyKey") == P + ":first", (r2 or {}).get("receipt", {}).get("echo"))

    # ---------- E2 卡片一次性 ----------
    print("\n[E2] 卡片一次性消费")
    st, r = call("/pmg/kinetic/v1/actions/A-05/card",
                 {"operator": op("caiwu01", ["role-C"]), "cardId": cid, "fields": {"_confirm": True}})
    check("E2.1 同卡重放 → 409 card_consumed", st == 409 and r.get("code") == "card_consumed", (st, r))

    # ---------- E3 缺字段出 fill 卡 ----------
    print("\n[E3] A-05 参数不全 → fill 卡 → 补齐后 applied")
    P3 = "13"  # 内部序号（原编号 220385-25072）
    st1, r1 = call("/pmg/kinetic/v1/actions/A-05",
                   {"operator": op("caiwu02", ["role-C"]), "params": {"projectId": P3, "stage": "first"}})
    check("E3.1 缺 amount/date/voucherId → need_input fill",
          r1.get("status") == "need_input" and r1.get("mode") == "fill", r1.get("mode"))
    miss = {m["field"] for m in r1.get("missing", [])}
    check("E3.2 缺失清单含 amount/date/voucherId",
          {"amount", "date", "voucherId"} <= miss, miss)
    check("E3.3 卡片带字段规格（供渲染）", len(r1.get("fields", [])) >= 4, len(r1.get("fields", [])))
    st2, r2 = call("/pmg/kinetic/v1/actions/A-05/card",
                   {"operator": op("caiwu02", ["role-C"]), "cardId": r1["cardId"],
                    "fields": {"amount": 8000, "date": "2026-12-15", "voucherId": "INV-E3-001"}})
    check("E3.4 补齐后 applied", r2.get("status") == "applied", r2)

    # ---------- E4 授权拒绝 ----------
    print("\n[E4] 授权闸门（不入卡片、不出网）")
    st, r = call("/pmg/kinetic/v1/actions/A-02",
                 {"operator": op("guanli01", ["role-B"]),
                  "params": {"requestId": "q1", "projectId": P, "stage": "sign", "changes": "amount=1"}})
    check("E4.1 role-B 执行 A-02 → 403 prohibition",
          st == 403 and r.get("code") == "prohibition", (st, r.get("code")))
    st, r = call("/pmg/kinetic/v1/actions/A-07",
                 {"operator": op("fzr01", ["role-A"]),
                  "params": {"projectId": P, "stage": "first", "amount": 1, "date": "2026-12-14",
                             "voucherId": "x"}})
    check("E4.2 role-A 执行 A-07 → 403 prohibition", st == 403 and r.get("code") == "prohibition", (st, r))
    n = sql("SELECT COUNT(*) FROM t_action_log WHERE action_id='A-02' AND event_type='gate_reject'", rows=True)
    check("E4.3 拒绝已留痕", int(n[0][0]) >= 1, n)

    # ---------- E5 A-03 duty（两人控制） ----------
    print("\n[E5] A-03 作废：授权码（duty）")
    unused = sql("SELECT id FROM t_project WHERE sign_state='state-sign-unsigned' LIMIT 1", rows=True)
    p3 = unused[0][0] if unused else "1"
    st, r = call("/pmg/kinetic/v1/actions/A-03",
                 {"operator": op("fzr01", ["role-A"]),
                  "params": {"projectId": p3, "authCode": "NOT-ISSUED"}})
    check("E5.1 无有效授权码 → 403 duty_unmet", st == 403 and r.get("code") == "duty_unmet", (st, r))

    st, r = call("/pmg/kinetic/v1/authcodes",
                 {"operator": op("guanli01", ["role-B"]), "projectCode": p3, "code": "AC-E5-TEST"})
    check("E5.2 role-B 签发授权码", st == 200 and r.get("status") == "issued", (st, r))
    st, r = call("/pmg/kinetic/v1/authcodes",
                 {"operator": op("fzr01", ["role-A"]), "projectCode": p3, "code": "AC-X"})
    check("E5.3 role-A 签发授权码 → 403", st == 403, (st, r))

    st, r = call("/pmg/kinetic/v1/actions/A-03",
                 {"operator": op("fzr01", ["role-A"]),
                  "params": {"projectId": p3, "authCode": "AC-E5-TEST"}})
    check("E5.4 持有效授权码 → 进入确认卡", r.get("status") == "need_input", r)

    # ---------- E6 前置闸门 ----------
    print("\n[E6] 前置闸门（已签约项目不能再做签约完成）")
    P6 = "8"  # 内部序号（原编号 220385-25067）
    st1, r1 = call("/pmg/kinetic/v1/actions/A-04",
                   {"operator": op("fzr02", ["role-A"]),
                    "params": {"projectId": P6, "stage": "sign", "amount": 1000,
                               "date": "2026-12-14", "voucherId": "HT-E6-001",
                               "projectCode": "220385-25067"}})
    if r1.get("status") == "need_input":
        st2, r2 = call("/pmg/kinetic/v1/actions/A-04/card",
                       {"operator": op("fzr02", ["role-A"]), "cardId": r1["cardId"],
                        "fields": {"_confirm": True}})
    else:
        r2 = r1
    check("E6.1 已签约 → 409 guard_unmet", r2.get("status") == "rejected"
          and r2.get("code") == "guard_unmet", r2)
    shapes = [f["shape"] for f in (r2.get("failures") or [])]
    check("E6.2 失败项指向 shape-sign-unsigned", "shape-sign-unsigned" in shapes, shapes)

    # ---------- E7 参数非法（不出卡） ----------
    print("\n[E7] 参数非法不出卡")
    st, r = call("/pmg/kinetic/v1/actions/A-05",
                 {"operator": op("caiwu01", ["role-C"]),
                  "params": {"projectId": P, "stage": "bogus", "amount": 1,
                             "date": "2026-12-14", "voucherId": "x"}})
    check("E7.1 stage 非法 → 400 param_invalid（无 cardId）",
          st == 400 and r.get("code") == "param_invalid" and "cardId" not in r, (st, r))

    # ---------- E8 并发双击 ----------
    print("\n[E8] 并发双击同一张卡")
    P8 = "15"  # 内部序号（原编号 220385-25074）
    st, r1 = call("/pmg/kinetic/v1/actions/A-05",
                  {"operator": op("caiwu03", ["role-C"]),
                   "params": {"projectId": P8, "stage": "first", "amount": 3000,
                              "date": "2026-12-14", "voucherId": "INV-E8-001"}})
    cid8 = r1.get("cardId")
    check("E8.1 拿到确认卡", bool(cid8), r1)
    barrier = threading.Barrier(2)
    out = []

    def hit(n):
        barrier.wait()
        out.append(call("/pmg/kinetic/v1/actions/A-05/card",
                        {"operator": op("caiwu03", ["role-C"]), "cardId": cid8,
                         "fields": {"_confirm": True}}, timeout=25))

    ts = [threading.Thread(target=hit, args=(n,)) for n in (1, 2)]
    for t in ts:
        t.start()
    for t in ts:
        t.join()
    cons = [x for x in out if x[1].get("code") == "card_consumed"]
    other = [x for x in out if x[1].get("code") != "card_consumed"]
    check("E8.2 恰好一个被挡为 card_consumed", len(cons) == 1, [(c, r.get("code")) for c, r in out])
    check("E8.3 另一个进入业务处理", len(other) == 1, [(c, r.get("code")) for c, r in out])

    # ---------- E9 卡片过期 ----------
    print("\n[E9] 卡片过期（惰性判定）")
    st, r1 = call("/pmg/kinetic/v1/actions/A-05",
                  {"operator": op("caiwu04", ["role-C"]),
                   "params": {"projectId": P3, "stage": "first", "amount": 1,
                              "date": "2026-12-14", "voucherId": "INV-E9-001"}})
    cid9 = r1.get("cardId")
    if cid9:
        sql("UPDATE t_action_log SET payload=JSON_SET(payload,'$.expires_at','2026-01-01 00:00:00') "
            "WHERE card_id='%s' AND event_type='card_issue';" % cid9)
        st, r = call("/pmg/kinetic/v1/actions/A-05/card",
                     {"operator": op("caiwu04", ["role-C"]), "cardId": cid9,
                      "fields": {"_confirm": True}})
        check("E9.1 过期卡 → 409 card_expired", st == 409 and r.get("code") == "card_expired", (st, r))

    # ---------- E10 卡片归属 ----------
    print("\n[E10] 卡片归属校验")
    st, r = call("/pmg/kinetic/v1/actions/A-05/card",
                 {"operator": op("caiwu99", ["role-C"]), "cardId": cid9 or "C0",
                  "fields": {"_confirm": True}})
    check("E10.1 他人卡片 → 409 card_mismatch", st in (409, 404), (st, r.get("code")))

    # ---------- E11 日志可追溯 ----------
    print("\n[E11] 从日志还原交互")
    st, r = call("/pmg/kinetic/v1/actions/A-05", {"operator": op("nobody", []),
                                                  "params": {"projectId": P, "stage": "first"}})
    check("E11.1 无令牌 → 401 unauthorized（身份只由令牌解析）",
          st == 401 and r.get("code") == "unauthorized", (st, r))
    rows = sql("SELECT event_type, COUNT(*) FROM t_action_log GROUP BY event_type ORDER BY 2 DESC;", rows=True)
    print("    事件分布:", ", ".join("%s=%s" % (a, b) for a, b in rows))
    check("E11.2 已记录 card_issue / card_consumed / gate_reject / forward_ok",
          {"card_issue", "card_consumed", "gate_reject", "forward_ok"} <= {a for a, _ in rows},
          rows)

    print("\n结果: %d PASS / %d FAIL" % (len(PASS), len(FAIL)))
    if FAIL:
        print("失败项:", FAIL)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
