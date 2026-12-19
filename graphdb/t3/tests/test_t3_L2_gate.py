# -*- coding: utf-8 -*-
"""T3 测试 L2：闸门层（39 格授权 + 特例 + 参数 + 前置）

不写库、不起服务。判据来自 Spec（pmg-def），取证打 pmg-vkg，样本取自 t_project。

用法：
    python graphdb/t3/tests/test_t3_L2_gate.py
    python graphdb/t3/tests/test_t3_L2_gate.py -v     # 打印每格明细
"""

import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
T3_DIR = os.path.dirname(HERE)          # graphdb/t3（gate.py / spec.py 所在）
sys.path.insert(0, T3_DIR)

import gate                      # noqa: E402
import spec as spec_mod          # noqa: E402

VERBOSE = "-v" in sys.argv
PASS, FAIL = [], []

DB = ["docker", "exec", "-i", "pmg-mysql", "mariadb", "-uroot", "-ppmg123",
      "-D", "pmg", "-N", "-B"]


def q(sql):
    p = subprocess.run(DB, input=sql + "\n", capture_output=True, text=True, encoding="utf-8")
    if p.returncode != 0:
        raise RuntimeError(p.stderr[:300])
    out = []
    for line in p.stdout.strip().split("\n"):
        if not line.strip():
            continue
        out.append([None if c == "NULL" else c for c in line.split("\t")])
    return out


def check(name, cond, detail=""):
    (PASS if cond else FAIL).append(name)
    print(("  PASS  " if cond else "  FAIL  ") + name + (("   <- " + str(detail)) if detail and not cond else ""))


def sec(t):
    print("\n" + t)


def main():
    S = spec_mod.Spec.load()
    ask = gate.make_ask_fn()
    ROLES = ["role-A", "role-B", "role-C"]

    # ---------- T1 39 格 ----------
    sec("[T1] G1 权限检查 13×3 = 39 格")
    truth = S.decision_table()
    bad = []
    for aid in S.kinetic_actions():
        for role in ROLES:
            exp, why = truth[(aid, role)]
            duty_ok = True if "A-03" != aid else True   # A-03 单独在 T2 测
            r = gate.authorize(S, aid, [role], auth_code_ok=duty_ok)
            got = "ALLOW" if r["ok"] else r["code"]
            okk = (got == "ALLOW") == (exp == "ALLOW")
            if not okk:
                bad.append((aid, role, exp, got))
            if VERBOSE:
                print("    %s %-7s exp=%-6s got=%-14s %s" % (aid, role, exp, got, r.get("reason", "")))
    check("T1.1 39 格全部符合 permission∧¬prohibition", not bad, bad[:4])
    n_allow = sum(1 for v in truth.values() if v[0] == "ALLOW")
    check("T1.2 期望 ALLOW=13 格", n_allow == 13, n_allow)

    # ---------- T2 特例 ----------
    sec("[T2] G1 特例")
    r = gate.authorize(S, "A-02", ["role-B"], auth_code_ok=None)
    check("T2.1 role-B 执行 A-02 → prohibition", r["code"] == "prohibition", r)

    r = gate.authorize(S, "A-07", ["role-A"], auth_code_ok=None)
    check("T2.2 role-A 执行 A-07 → prohibition（出纳动作）", r["code"] == "prohibition", r)

    r = gate.authorize(S, "A-03", ["role-A"], auth_code_ok=None)
    check("T2.3 A-03 无授权码 → duty_unmet", r["code"] == "duty_unmet", r)
    r = gate.authorize(S, "A-03", ["role-A"], auth_code_ok=True)
    check("T2.4 A-03 持授权码 → ALLOW", r["ok"], r)

    # 注入冲突：同一角色既有许可又被禁止 → 禁止必须胜出
    import copy
    S2 = copy.deepcopy(S)
    S2.actions["A-99"] = dict(S2.actions["A-01"])
    S2.actions["A-99"].update({"id": "A-99", "permission": ["role-A"], "prohibition": ["role-A"],
                               "duty": []})
    r = gate.authorize(S2, "A-99", ["role-A"], auth_code_ok=None)
    check("T2.5 注入冲突（perm∧proh 同角色）→ prohibition 优先", r["code"] == "prohibition", r)

    r = gate.authorize(S, "A-77", ["role-A"], auth_code_ok=None)
    check("T2.6 未声明动作 → unknown_action", r["code"] == "unknown_action", r)

    # ---------- T3 参数 ----------
    sec("[T3] G2 参数校验")
    extra = gate.DEFAULT_EXTRA_REQUIRED
    r = gate.validate(S, "A-01", {}, extra)
    got_missing = {m["field"] for m in r.get("missing", [])}
    check("T3.1 A-01 空参 → param_missing", r["code"] == "param_missing", r["code"])
    check("T3.2 A-01 缺 projectName/stage（不要求 projectId）",
          {"projectName", "stage"} <= got_missing and "projectId" not in got_missing, got_missing)
    check("T3.3 A-01 amount/date/voucherId 因 requiredExtra 也必填",
          {"amount", "date", "voucherId"} <= got_missing, got_missing)
    check("T3.4 缺字段返回 need_input=True", r.get("need_input") is True, r.get("need_input"))

    full = {"projectName": "测试项目", "stage": "sign", "amount": 1000, "date": "2026-12-14",
            "voucherId": "V1"}
    r = gate.validate(S, "A-01", full, extra)
    check("T3.5 A-01 参数齐备 → pass", r["ok"], r)

    r = gate.validate(S, "A-01", dict(full, stage="bogus"), extra)
    check("T3.6 stage 非法 → param_invalid（不出卡）", r["code"] == "param_invalid", r)

    r = gate.validate(S, "A-01", dict(full, amount="abc"), extra)
    check("T3.7 amount 非数字 → param_invalid", r["code"] == "param_invalid", r)

    r = gate.validate(S, "A-01", dict(full, amount="1234.56"), extra)
    check("T3.8 amount 字符串数字 → 接受并转 float", r["ok"] and r["params"]["amount"] == 1234.56, r)

    r = gate.validate(S, "A-01", dict(full, stage="stage-sign"), extra)
    check("T3.9 stage 全名 stage-sign 也接受", r["ok"], r)

    r = gate.validate(S, "A-04", {"projectId": "x", "stage": "sign", "amount": 1, "date": "2026-01-01"})
    check("T3.10 A-04 缺 voucherId → missing", r["code"] == "param_missing"
          and any(m["field"] == "voucherId" for m in r["missing"]), r)

    r = gate.validate(S, "A-04", {"projectId": "x", "stage": "sign", "amount": 1,
                                  "date": "2026-01-01", "voucherId": "v", "approver": "someone"})
    check("T3.11 param-approver 已废弃：不校验且列入 ignored",
          r["ok"] and "approver" in r.get("ignored", []), r)

    r = gate.validate(S, "A-03", {"projectId": "x"})
    check("T3.12 A-03 缺 authCode → missing", r["code"] == "param_missing"
          and any(m["field"] == "authCode" for m in r["missing"]), r)

    # ---------- T4 前置（真实项目） ----------
    sec("[T4] G3 前置条件（打 pmg-vkg 真实数据）")
    # 前置判定打 pmg-vkg，实例 IRI 由内部序号（t_project.id）构造
    sign_unsigned = q("SELECT id FROM t_project WHERE sign_state='state-sign-unsigned' LIMIT 1")
    c_unsigned = sign_unsigned[0][0] if sign_unsigned else None
    print("  样本：未签约 =", c_unsigned)

    accept_absent = q("SELECT id FROM t_project WHERE milestone='ms-first' "
                      "AND accept_state IS NULL AND first_state='state-first-paid' LIMIT 1")
    c_accept_absent = accept_absent[0][0] if accept_absent else None
    print("  样本：验收未建档 =", c_accept_absent)

    accept_pending = q("SELECT id FROM t_project WHERE milestone='ms-first' "
                       "AND accept_state='state-accept-pending' LIMIT 1")
    c_accept_pending = accept_pending[0][0] if accept_pending else None
    print("  样本：验收中 =", c_accept_pending)

    signed = q("SELECT id FROM t_project WHERE sign_state='state-sign-signed' LIMIT 1")
    c_signed = signed[0][0] if signed else None
    print("  样本：已签约 =", c_signed)

    ms_accept = q("SELECT id FROM t_project WHERE milestone='ms-accept' LIMIT 1")
    c_ms_accept = ms_accept[0][0] if ms_accept else None
    print("  样本：里程碑验收 =", c_ms_accept)

    if c_unsigned:
        r = gate.precondition(S, "A-04", c_unsigned, ask)
        check("T4.1 A-04 未签约项目 → 前置通过（凭证形状 skipped）", r["ok"], r)
        check("T4.2 凭证类形状被标记 skipped 而非失败",
              any("voucher" in s["shape"] for s in r.get("skipped", [])), r.get("skipped"))

    if c_signed:
        r = gate.precondition(S, "A-04", c_signed, ask)
        check("T4.3 A-04 已签约项目 → guard_unmet（非未签约状态）", r["code"] == "guard_unmet", r)
        why = [f["shape"] for f in r.get("failures", [])]
        check("T4.4 失败项指向 shape-sign-unsigned", "shape-sign-unsigned" in why, why)

    if c_accept_absent:
        r = gate.precondition(S, "A-08", c_accept_absent, ask)
        check("T4.5 A-08 里程碑首付+验收未建档 → 前置通过", r["ok"], r)

    if c_accept_pending:
        r = gate.precondition(S, "A-08", c_accept_pending, ask)
        check("T4.6 A-08 验收已建档 → guard_unmet（不能重复登记）", r["code"] == "guard_unmet", r)
        r = gate.precondition(S, "A-09", c_accept_pending, ask)
        check("T4.7 A-09 验收中 → 前置通过", r["ok"], r)

    if c_ms_accept:
        r = gate.precondition(S, "A-11", c_ms_accept, ask)
        check("T4.8 A-11 里程碑非尾款 → guard_unmet", r["code"] == "guard_unmet", r)

    # ---------- T5 NOT EXISTS 改写 ----------
    sec("[T5] NOT EXISTS 改写可执行性（Ontop 实测）")
    r = gate.precondition(S, "A-04", c_unsigned, ask, strict_unavailable=True)
    check("T5.1 凭证形状严格模式不抛 500（改写生效）", r["code"] in ("guard_unmet", "pass"), r.get("code"))
    why = [f["shape"] for f in r.get("failures", [])]
    check("T5.2 无凭证数据 → 判为缺失（shape-voucher-contract）",
          "shape-voucher-contract" in why, why)

    sample = ("SELECT $this WHERE { FILTER NOT EXISTS { $this pm:projectHasDocument ?d . "
              "?d pm:voucherType pm:vtype-contract } }")
    rw = gate.rewrite_not_exists(sample)
    check("T5.3 改写输出不含 NOT EXISTS", "NOT EXISTS" not in rw.upper(), rw)
    check("T5.4 改写输出含 OPTIONAL + !BOUND", "OPTIONAL" in rw and "!BOUND" in rw, rw)

    # ---------- 汇总 ----------
    print("\n结果: %d PASS / %d FAIL" % (len(PASS), len(FAIL)))
    if FAIL:
        print("失败项:", FAIL)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
