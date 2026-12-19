#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T1-3 回灌后逐字段字节级比对。

用 docker exec + mariadb --raw -N -B 将源库与 onto 库各表按主键排序导出，
对字节流做 md5 比对，规避 MariaDB EXCEPT 在 utf8mb4_bin LONGTEXT 列上的 1271 collation 冲突。
用法：python onto/scripts/verify_seed.py
"""
import hashlib
import subprocess
import sys

CONTAINER = "pmg-mysql"
MYSQL = ["mariadb", "-uroot", "-ppmg123", "-N", "-B", "--raw"]

# (源库.表, onto.表, ORDER BY 子句)
TABLES = [
    ("pmg.t_project", "onto.t_project", "id"),
    ("pmg.t_event", "onto.t_event", "occurred_at, event_no"),
    ("pmg.t_voucher", "onto.t_voucher", "voucher_no"),
    ("pmg.t_ext_fact", "onto.t_ext_fact", "domain, project_id"),
    ("pmg.t_action_log", "onto.t_action_log", "log_id"),
    ("pmg.bkn_project_test", "onto.bkn_project_test", "id"),
    ("pmg_gov.t_user_token", "onto.t_user_token", "user_id"),
    ("pmg_gov.t_query_role", "onto.t_query_role", "role"),
    ("pmg_gov.t_gate_config", "onto.t_gate_config", "cfg_key"),
    ("pmg_gov.t_authz_scope", "onto.t_authz_scope", "principal_type, principal_id, project_code"),
    ("pmg_audit.t_query_log", "onto.t_query_log", "seq"),
    ("pmg_audit.t_audit_head", "onto.t_audit_head", "id"),
    ("pmg_audit.t_audit_anchor", "onto.t_audit_anchor", "anchor_day"),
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
