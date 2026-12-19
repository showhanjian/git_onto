#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
T1-1 单库 onto 建库授权执行器（幂等）。

阶段：
  accounts  建库 + 建四账号（随机口令注入，USAGE 级）—— T1-1 执行
  tables    表级授权（需 13 表已由 T1-2 建成）—— T1-2 后执行
  verify    验证完成标准（SHOW GRANTS 无库级/ALL/DDL；四账号可连；1142 负向）
  show-env  仅打印脱敏后的连接信息（不打印口令）

口令策略：首次运行生成 32 位随机口令写入 onto/conf/db.env（chmod 600，不入库），
         后续运行复用；SQL 模板占位符由本脚本从 db.env 注入，任何入库文件不含真实口令。

用法：
  python onto/scripts/apply_grants.py accounts
  python onto/scripts/apply_grants.py tables
  python onto/scripts/apply_grants.py verify
"""
import os
import re
import secrets
import stat
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))  # onto/
CONF = os.path.join(ROOT, "conf", "db.env")
SQL_ACCOUNTS = os.path.join(ROOT, "db", "schema", "00-grants.sql")
SQL_TABLES = os.path.join(ROOT, "db", "schema", "00-grants-tables.sql")
CONTAINER = "pmg-mysql"
ROOT_USER = "root"
ROOT_PWD = "pmg123"  # 现网容器既有 root 口令，仅初始化用
ACCOUNTS = ["onto_app", "onto_ro", "onto_gov_app", "onto_audit_app"]
ENV_KEYS = {
    "onto_app": "ONTO_APP_PASSWORD",
    "onto_ro": "ONTO_RO_PASSWORD",
    "onto_gov_app": "ONTO_GOV_APP_PASSWORD",
    "onto_audit_app": "ONTO_AUDIT_APP_PASSWORD",
}

BUSINESS_TABLES = [
    "t_project", "t_event", "t_voucher", "t_ext_fact", "t_action_log", "bkn_project_test",
]
GOV_TABLES = ["t_user_token", "t_query_role", "t_gate_config", "t_authz_scope"]
AUDIT_TABLES = ["t_query_log", "t_audit_head", "t_audit_anchor"]
ALL_TABLES = BUSINESS_TABLES + GOV_TABLES + AUDIT_TABLES


def ensure_env():
    """首次生成随机口令写入 db.env（600），后续复用。返回 {账号: 口令}。"""
    values = {}
    if os.path.exists(CONF):
        with open(CONF, encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if line and not line.startswith("#") and "=" in line:
                    k, v = line.split("=", 1)
                    values[k.strip()] = v.strip()
    changed = False
    for acct, key in ENV_KEYS.items():
        if not values.get(key):
            values[key] = secrets.token_urlsafe(24)
            changed = True
    if changed or not os.path.exists(CONF):
        os.makedirs(os.path.dirname(CONF), exist_ok=True)
        lines = [
            "# 本地生成，勿入库；由 apply_grants.py 维护。",
            "# 首次生成时间见文件修改时间；口令仅存本文件与容器 mysql.user。",
        ]
        for key in ENV_KEYS.values():
            lines.append("%s=%s" % (key, values[key]))
        lines += [
            "",
            "DB_URL=jdbc:mariadb://127.0.0.1:3306/onto?useUnicode=true&characterEncoding=utf8",
            "DB_HOST=127.0.0.1",
            "DB_PORT=3306",
            "DB_NAME=onto",
        ]
        with open(CONF, "w", encoding="utf-8") as f:
            f.write("\n".join(lines) + "\n")
        os.chmod(CONF, stat.S_IRUSR | stat.S_IWUSR)  # 600
    return values


def mariadb(sql, user=ROOT_USER, pwd=ROOT_PWD, database=None):
    """通过 docker exec 把 SQL 经 stdin 传给 mariadb，返回 (rc, stdout, stderr)。"""
    cmd = ["docker", "exec", "-i", CONTAINER, "mariadb", "-u" + user, "-p" + pwd, "-N", "-B"]
    if database:
        cmd.append(database)
    p = subprocess.run(cmd, input=sql, capture_output=True, text=True, encoding="utf-8")
    return p.returncode, p.stdout or "", p.stderr or ""


def render_accounts(env):
    sql = open(SQL_ACCOUNTS, encoding="utf-8").read()
    for acct, key in ENV_KEYS.items():
        sql = sql.replace("{{%s}}" % key, env[key])
    return sql


def phase_accounts():
    env = ensure_env()
    sql = render_accounts(env)
    rc, out, err = mariadb(sql)
    print("[accounts] rc=%d" % rc)
    if out.strip():
        print(out.strip())
    if err.strip():
        print(err.strip())
    return 0 if rc == 0 else 1


def phase_tables():
    # 前置校验：13 表须齐备，否则拒绝授权（避免对不存在表 GRANT 触发 1146）
    rc, out, err = mariadb(
        "SELECT TABLE_NAME FROM information_schema.TABLES "
        "WHERE TABLE_SCHEMA='onto' AND TABLE_TYPE='BASE TABLE';"
    )
    present = {x.strip() for x in out.splitlines() if x.strip()}
    missing = [t for t in ALL_TABLES if t not in present]
    if missing:
        print("[tables] 前置不满足，缺少表: %s" % ", ".join(missing))
        print("[tables] 请先执行 T1-2 建表。未执行任何授权。")
        return 1
    # 过程 sp_audit_append 也须存在
    rc2, out2, _ = mariadb(
        "SELECT ROUTINE_NAME FROM information_schema.ROUTINES "
        "WHERE ROUTINE_SCHEMA='onto' AND ROUTINE_NAME='sp_audit_append';"
    )
    if "sp_audit_append" not in out2:
        print("[tables] 前置不满足：过程 onto.sp_audit_append 不存在。未执行任何授权。")
        return 1
    sql = open(SQL_TABLES, encoding="utf-8").read()
    rc3, out3, err3 = mariadb(sql)
    print("[tables] rc=%d" % rc3)
    if out3.strip():
        print(out3.strip())
    if err3.strip():
        print(err3.strip())
    return 0 if rc3 == 0 else 1


def _grants_of(acct):
    rc, out, err = mariadb("SHOW GRANTS FOR '%s'@'%%';" % acct)
    return rc, out, err


def phase_verify():
    env = ensure_env()
    ok = True
    print("[verify] === A. SHOW GRANTS 无库级/ALL/DDL ===")
    for acct in ACCOUNTS:
        rc, out, err = _grants_of(acct)
        if rc != 0:
            print("  %-16s 取授权失败: %s" % (acct, err.strip()))
            ok = False
            continue
        bad = []
        for line in out.splitlines():
            # 只看 ON 子句右侧的授权对象与权限词，排除语句关键字 GRANT/TO/IDENTIFIED
            m = re.search(r"^GRANT\s+(.+?)\s+ON\s+(\S+)\s+TO\s", line, re.I)
            if not m:
                continue
            privs, target = m.group(1).upper(), m.group(2)
            if re.search(r"\bonto\.\*", target, re.I):
                bad.append("ON onto.*")
            if "ALL" in privs or "ALL PRIVILEGES" in privs:
                bad.append("ALL")
            if any(p in privs for p in ("CREATE", "ALTER", "DROP", "TRIGGER", "REFERENCES", "INDEX")):
                bad.append("DDL")
            # USAGE 是账号默认最小权限（无对象访问权），不算违规
        flag = "OK" if not bad else "FAIL(" + ",".join(sorted(set(bad))) + ")"
        print("  %-16s %s" % (acct, flag))
        if bad:
            ok = False

    print("[verify] === B. 四账号认证可连（不指定库，表级授权待 T1-2）===")
    for acct in ACCOUNTS:
        rc, out, err = mariadb("SELECT 1;", user=acct, pwd=env[ENV_KEYS[acct]])
        flag = "OK" if rc == 0 and out.strip() == "1" else "FAIL(%s)" % err.strip()[:60]
        print("  %-16s %s" % (acct, flag))
        if rc != 0:
            ok = False

    print("[verify] === C. onto_ro 查 t_user_token 期望 1142 ===")
    rc_t, out_t, _ = mariadb(
        "SELECT TABLE_NAME FROM information_schema.TABLES "
        "WHERE TABLE_SCHEMA='onto' AND TABLE_NAME='t_user_token';"
    )
    if "t_user_token" not in out_t:
        # 表级授权/1142 依赖 T1-2 建表；T1-1 阶段无表属预期，不判失败
        print("  SKIP (t_user_token 未建，表级授权与 1142 验证待 T1-2 后执行)")
    else:
        rc, out, err = mariadb(
            "SELECT token_jti FROM onto.t_user_token LIMIT 1;",
            user="onto_ro", pwd=env[ENV_KEYS["onto_ro"]],
        )
        if rc != 0 and "1142" in err:
            print("  OK  (ERROR 1142 权限不足)")
        else:
            print("  FAIL rc=%d out=%s err=%s" % (rc, out.strip()[:60], err.strip()[:120]))
            ok = False

    print("[verify] 结论: %s" % ("通过（C 项待 T1-2）" if ok else "存在未通过项")
          + ("  [T1-1 阶段]" if "t_user_token" not in out_t else "  [含表级验证]"))
    return 0 if ok else 1


def phase_show_env():
    print("db.env 路径: %s (存在=%s)" % (CONF, os.path.exists(CONF)))
    print("口令: 已生成则不显示（脚本不打印口令）")
    print("DB_URL=jdbc:mariadb://127.0.0.1:3306/onto?useUnicode=true&characterEncoding=utf8")


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    phase = sys.argv[1]
    return {
        "accounts": phase_accounts,
        "tables": phase_tables,
        "verify": phase_verify,
        "show-env": phase_show_env,
    }.get(phase, lambda: (print("未知阶段: %s" % phase), 2)[1])()


if __name__ == "__main__":
    sys.exit(main())
