# -*- coding: utf-8 -*-
"""四服务接口冒烟：17 个用例，覆盖 12 端点 + 幂等/并发/错误码/隔离。

前置：python graphdb/t3/ext_services.py --init --seed 已执行，四服务在 7311-7314 运行
用法：python graphdb/t3/tests/test_ext_services.py
"""
import json
import subprocess
import sys
import urllib.request
import urllib.error

BASE = {"contract": "http://127.0.0.1:7311", "first": "http://127.0.0.1:7312",
        "acceptance": "http://127.0.0.1:7313", "final": "http://127.0.0.1:7314"}
C = "9001"                      # 项目内部序号（t_project.id 语义；本用例不依赖 t_project 行）
PASS, FAIL = [], []


def reset():
    """清掉上轮用例数据，保证可重复执行。"""
    subprocess.run(["docker", "exec", "-i", "pmg-mysql", "mariadb", "-uroot", "-ppmg123", "-D", "pmg", "-N", "-B"],
                   input=f"DELETE FROM t_ext_fact WHERE project_id = {C};\n",
                   capture_output=True, text=True)


def call(domain, path, body=None, idem=None, if_match=None):
    url = BASE[domain] + path
    data = json.dumps(body or {}, ensure_ascii=False).encode()
    req = urllib.request.Request(url, data=data, method="POST")
    req.add_header("Content-Type", "application/json")
    if idem:
        req.add_header("Idempotency-Key", idem)
    if if_match:
        req.add_header("If-Match", str(if_match))
    try:
        with urllib.request.urlopen(req, timeout=8) as r:
            return r.status, json.loads(r.read().decode())
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read().decode())


def get(domain, path):
    try:
        with urllib.request.urlopen(BASE[domain] + path, timeout=8) as r:
            return r.status, json.loads(r.read().decode())
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read().decode())


def check(no, desc, cond, extra=""):
    (PASS if cond else FAIL).append(no)
    print(("  PASS " if cond else "  FAIL ") + f"{no:<4}{desc}  {extra}")


def main():
    reset()
    # 1 登记（首付）
    code, r = call("first", f"/receipts/{C}/expect", {"amount": 30000, "date": "2026-12-14", "docNo": "INV-T1"}, "k1")
    check("C01", "首付登记 → expecting", code == 200 and r["authoritative"]["state"] == "expecting"
          and r["authoritative"]["ontoState"] == "state-first-unpaid" and r["authoritative"]["version"] == 1,
          f"http={code} v={r.get('authoritative', {}).get('version')}")

    # 2 重复登记
    code, r = call("first", f"/receipts/{C}/expect", {"amount": 30000, "date": "2026-12-14", "docNo": "INV-T1"}, "k2")
    check("C02", "重复登记 → 409 state_conflict", code == 409 and r["code"] == "state_conflict", f"http={code} {r.get('code')}")

    # 3 同幂等键重投
    code, r = call("first", f"/receipts/{C}/expect", {"amount": 30000, "date": "2026-12-14", "docNo": "INV-T1"}, "k1")
    check("C03", "同键重投 → 原回执 replayed", code == 200 and r["echo"]["replayed"] is True
          and r["authoritative"]["version"] == 1, f"v={r.get('authoritative', {}).get('version')}")

    # 4 变更
    code, r = call("first", f"/receipts/{C}/amend", {"amount": 31000, "date": "2026-12-15", "docNo": "INV-T2"}, "k3")
    check("C04", "首付变更 → 金额更新 v2", code == 200 and r["authoritative"]["amount"] == 31000.0
          and r["authoritative"]["version"] == 2, f"amount={r.get('authoritative', {}).get('amount')}")

    # 5 完成缺到账流水
    code, r = call("first", f"/receipts/{C}/confirm", {"amount": 31000, "date": "2026-12-16"}, "k4")
    check("C05", "完成缺 bankRef → 400", code == 400 and r["code"] == "param_invalid", f"http={code} {r.get('code')}")

    # 6 完成
    code, r = call("first", f"/receipts/{C}/confirm", {"amount": 31000, "date": "2026-12-16",
                                                      "bankRef": "BR-T1", "docNo": "INV-T2"}, "k5")
    check("C06", "首付完成 → received/paid v3", code == 200 and r["authoritative"]["state"] == "received"
          and r["authoritative"]["ontoState"] == "state-first-paid" and r["authoritative"]["version"] == 3,
          f"state={r.get('authoritative', {}).get('state')}")

    # 7 重复完成
    code, r = call("first", f"/receipts/{C}/confirm", {"amount": 31000, "date": "2026-12-16", "bankRef": "BR-T2"}, "k6")
    check("C07", "重复完成 → 409 duplicate", code == 409 and r["code"] == "duplicate", f"http={code} {r.get('code')}")

    # 8 CAS 版本冲突
    code, r = call("first", f"/receipts/{C}/amend", {"amount": 32000, "date": "2026-12-17", "docNo": "INV-T3"}, "k7", if_match=1)
    check("C08", "If-Match 过期 → 409 version_conflict", code == 409 and r["code"] == "version_conflict", f"http={code} {r.get('code')}")

    # 9 合同登记 + 金额不一致完成
    code, r = call("contract", f"/contracts/{C}/draft", {"projectName": "接口测试项目", "amount": 100000, "date": "2026-12-14", "docNo": "HT-T1"}, "s1")
    check("C09", "合同登记 → draft/unsigned", code == 200 and r["authoritative"]["ontoState"] == "state-sign-unsigned", f"http={code}")
    code, r = call("contract", f"/contracts/{C}/confirm", {"projectCode": "EXT-T-9001", "amount": 120000, "date": "2026-12-14", "docNo": "HT-T1"}, "s2")
    check("C10", "完成金额不一致 → 422", code == 422 and r["code"] == "business_rejected", f"http={code} {r.get('code')}")
    code, r = call("contract", f"/contracts/{C}/confirm", {"projectCode": "EXT-T-9001", "amount": 100000, "date": "2026-12-14", "docNo": "HT-T1"}, "s2")
    check("C11", "合同完成 → effective/signed", code == 200 and r["authoritative"]["ontoState"] == "state-sign-signed", f"http={code}")

    # 12 服务隔离：同一项目序号在 first 与 contract 各自一条
    code, r = call("contract", f"/contracts/{C}/draft", {"projectName": "接口测试项目", "amount": 5000, "date": "2026-12-14", "docNo": "HT-T2"}, "s3")
    code2, r2 = get("contract", f"/facts/{C}")
    code3, r3 = get("first", f"/facts/{C}")
    check("C12", "服务隔离：同 code 两域互不覆盖", code2 == 200 and code3 == 200
          and r2["authoritative"]["state"] == "effective" and r3["authoritative"]["state"] == "received",
          f"contract={r2['authoritative']['state']} first={r3['authoritative']['state']}")

    # 13 验收 fail
    call("acceptance", f"/acceptances/{C}/create", {"amount": 90000, "date": "2026-12-14", "docNo": "ACC-T1"}, "a1")
    code, r = call("acceptance", f"/acceptances/{C}/confirm", {"conclusion": "fail", "date": "2026-12-15"}, "a2")
    code2, r2 = get("acceptance", f"/facts/{C}")
    check("C13", "验收 fail → 422 且状态仍 pending", code == 422 and r2["authoritative"]["state"] == "pending",
          f"http={code} state={r2['authoritative']['state']}")

    # 14 验收 pass
    code, r = call("acceptance", f"/acceptances/{C}/confirm", {"conclusion": "pass", "date": "2026-12-15"}, "a3")
    check("C14", "验收 pass → passed", code == 200 and r["authoritative"]["ontoState"] == "state-accept-passed", f"http={code}")

    # 15 尾款
    call("final", f"/receipts/{C}/expect", {"amount": 70000, "date": "2026-12-14", "docNo": "INV2-T1"}, "f1")
    code, r = call("final", f"/receipts/{C}/confirm", {"amount": 70000, "date": "2026-12-15", "bankRef": "BR2-T1"}, "f2")
    check("C15", "尾款完成 → received/paid", code == 200 and r["authoritative"]["ontoState"] == "state-final-paid", f"http={code}")

    # 16 缺幂等键
    code, r = call("first", f"/receipts/{C}/amend", {"amount": 1}, None)
    check("C16", "缺 Idempotency-Key → 400", code == 400 and r["code"] == "param_invalid", f"http={code} {r.get('code')}")

    # 17 未完成就查不到
    code, r = get("final", "/facts/999999")
    check("C17", "不存在项目 → 404（含非法序号）", code == 404 and get("first", "/facts/abc")[0] == 404, f"http={code}")

    print(f"\n结果：{len(PASS)}/{len(PASS) + len(FAIL)} 通过" + (f"，失败 {FAIL}" if FAIL else ""))
    return 0 if not FAIL else 1


if __name__ == "__main__":
    sys.exit(main())
