#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""历史数据回灌（T1-3 口径）逐字段字节级比对 — 平台库治理 2 表。

业务事实 3 表（t_project/t_event/t_voucher）归属业务库 pmg，不再复制到 onto，故不在此比对；
t_audit_log 为统一留痕表：由 sp_event_append 追加并计算哈希链，校验请改用 db/seed/04-verify.sql
（bad_rowhash=0 / chain_broken=0 / first_prev_zero=1 / seq_gap=0）。
用法：python onto/scripts/verify_seed.py
"""
import hashlib
import subprocess
import sys

CONTAINER = "pmg-mysql"
MYSQL = ["mariadb", "-uroot", "-ppmg123", "-N", "-B", "--raw"]

# (源库.表, onto.表, ORDER BY 子句)：仅平台库运行依赖 2 表（业务事实 3 表在 pmg，不比对）
TABLES = [
    ("pmg_gov.t_user_token", "onto.t_user_token", "user_id"),
    ("pmg_gov.t_gate_config", "onto.t_gate_config", "cfg_key"),
]


def dump_md5(full_table: str, order_by: str) -> str:
    sql = f"SELECT * FROM {full_table} ORDER BY {order_by};"
    cmd = ["docker", "exec", "-i", CONTAINER] + MYSQL + ["-e", sql]
    proc = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if proc.returncode != 0:
        raise RuntimeError(f"dump failed for {full_table}: {proc.stderr.decode('utf-8', 'replace')}")
    return hashlib.md5(proc.stdout).hexdigest()


def main() -> int:
    failed = 0
    print(f"{'table':<28} {'src_md5':<34} {'dst_md5':<34} result")
    print("-" * 108)
    for src, dst, order in TABLES:
        s = dump_md5(src, order)
        d = dump_md5(dst, order)
        ok = s == d
        if not ok:
            failed += 1
        print(f"{dst:<28} {s:<34} {d:<34} {'MATCH' if ok else 'DIFF'}")
    print("-" * 108)
    print(f"RESULT: {len(TABLES) - failed}/{len(TABLES)} tables byte-identical")
    return 0 if failed == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
