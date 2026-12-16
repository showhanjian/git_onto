# -*- coding: utf-8 -*-
"""T3 测试 L3：日志层（一次性消费 / 状态推导 / 事件约束）

核心验证：两个线程同毫秒提交同一张卡，必须恰好一个成功、一个 1062。
这是"卡片不落状态字段、只写日志"方案唯一的真风险点。

用法：
    python graphdb/t3/tests/test_t3_L3_log.py
"""

import hashlib
import json
import os
import subprocess
import sys
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))
T3_DIR = os.path.dirname(HERE)          # graphdb/t3（sql/ 所在）

DB = ["docker", "exec", "-i", "pmg-mysql", "mariadb", "-uroot", "-ppmg123",
      "-D", "pmg", "-N", "-B"]

PASS, FAIL = [], []


def sql(stmt, ok_codes=(0,)):
    p = subprocess.run(DB, input=stmt + "\n", capture_output=True, text=True, encoding="utf-8")
    return p.returncode, (p.stdout or "").strip(), (p.stderr or "").strip()


def errno_of(stderr):
    import re
    m = re.search(r"ERROR (\d+)", stderr)
    return int(m.group(1)) if m else None


def check(name, cond, detail=""):
    (PASS if cond else FAIL).append(name)
    print(("  PASS  " if cond else "  FAIL  ") + name + (("   <- " + str(detail)) if detail and not cond else ""))


def sha(payload):
    return hashlib.sha256(json.dumps(payload, sort_keys=True).encode()).hexdigest()


def ev(trace, card, actor, aid, code, etype, outcome, payload, card_id_col="AUTO"):
    cid = "NULL" if card is None else "'%s'" % card
    if card_id_col == "AUTO":
        pass
    pj = "NULL" if payload is None else "'%s'" % json.dumps(payload, ensure_ascii=False).replace("'", "''")
    return ("INSERT INTO t_action_log (trace_id,card_id,actor,action_id,project_id,"
            "event_type,outcome,payload,payload_sha) VALUES ('%s',%s,'%s','%s',%s,'%s','%s',%s,'%s');"
            % (trace, cid, actor, aid, code, etype, outcome, pj, sha(payload or {})))


def main():
    print("[准备] 重建日志表")
    sql_path = os.path.join(T3_DIR, "sql", "02-action-log.sql")
    rc, out, err = sql(open(sql_path, encoding="utf-8").read())
    if rc != 0:
        print("建表失败:", err[:300])
        return 1

    # ---------- L3.1 事件约束 ----------
    print("\n[A] 事件与约束")
    rc, _, err = sql(ev("t1", None, "role-C", "A-05", 1, "gate_reject", "reject", {"a": 1}))
    check("A1 gate_reject 可无 card_id", rc == 0, err)
    rc, _, err = sql(ev("t1", "C1", "role-C", "A-05", 1, "card_issue", "pending", {"missing": ["amount"]}))
    check("A2 card_issue 需带 card_id", rc == 0, err)
    rc, _, err = sql(ev("t2", None, "role-C", "A-05", 1, "card_issue", "pending", {}))
    check("A3 card_issue 缺 card_id → CHECK 拒绝", errno_of(err) == 4025, err)
    rc, _, err = sql(ev("t3", None, "role-C", "A-05", 1, "bogus_event", "pass", {}))
    check("A4 未知 event_type → CHECK 拒绝", errno_of(err) == 4025, err)

    # ---------- L3.2 状态推导 ----------
    print("\n[B] 卡片状态由事件推导（不落 status 字段）")
    q = ("SELECT COUNT(*) FROM t_action_log a WHERE a.card_id='C1' AND a.event_type='card_issue' "
         "AND NOT EXISTS (SELECT 1 FROM t_action_log b WHERE b.card_id='C1' "
         "AND b.event_type IN ('card_consumed','card_cancelled'));")
    rc, out, err = sql(q)
    check("B1 有 issue 无 consumed → 卡片开着", out.strip() == "1", out)

    rc, _, err = sql(ev("t4", "C1", "role-C", "A-05", 1, "card_consumed", "pass", {"amount": 100}))
    check("B2 首次消费成功", rc == 0, err)
    rc, out, _ = sql(q)
    check("B3 消费后卡片关闭", out.strip() == "0", out)

    # ---------- L3.3 并发双击 ----------
    print("\n[C] 并发提交同一张卡（关键）")
    rounds_ok = 0
    rounds = 5
    for i in range(rounds):
        card = "C%04d" % (100 + i)
        sql(ev("p%d" % i, card, "role-C", "A-05", 1, "card_issue", "pending", {"missing": ["amount"]}))
        barrier = threading.Barrier(2)
        results = []

        def worker(n):
            barrier.wait()
            rc, out, err = sql(ev("p%d" % i, card, "role-C", "A-05", 1,
                                  "card_consumed", "pass", {"amount": 100 + n, "worker": n}))
            results.append((rc, errno_of(err)))

        ts = [threading.Thread(target=worker, args=(n,)) for n in (1, 2)]
        for t in ts:
            t.start()
        for t in ts:
            t.join()

        syntax = [x for x in results if x[0] != 0 and x[1] == 1062]
        succ = [x for x in results if x[0] == 0]
        if len(succ) == 1 and len(syntax) == 1:
            rounds_ok += 1
        else:
            print("    第 %d 轮异常: %s" % (i + 1, results))
    check("C1 5 轮并发，每轮恰好 1 成功 1 个 1062", rounds_ok == rounds, "%d/%d" % (rounds_ok, rounds))

    rc, out, err = sql("SELECT COUNT(*) FROM t_action_log WHERE card_id LIKE 'C01%' AND event_type='card_consumed';")
    check("C2 5 张卡共 5 条消费记录（无重复）", out.strip() == "5", out)

    # ---------- L3.4 审计可读 ----------
    print("\n[D] 从日志还原一次交互")
    rc, out, err = sql("SELECT event_type,outcome,actor FROM t_action_log WHERE card_id='C1' ORDER BY log_id;")
    rows = [r for r in out.split("\n") if r]
    check("D1 C1 轨迹 = issue → consumed", [r.split("\t")[0] for r in rows] == ["card_issue", "card_consumed"], rows)
    if rows:
        print("    轨迹:", " → ".join(r.replace("\t", "/") for r in rows))

    print("\n结果: %d PASS / %d FAIL" % (len(PASS), len(FAIL)))
    if FAIL:
        print("失败项:", FAIL)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
