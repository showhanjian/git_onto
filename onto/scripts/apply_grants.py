#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""单库 onto 建库授权执行器（幂等；N2：目标为远端 MySQL 5.7，不再依赖本地 docker 容器）。

执行通道：统一经 onto_admin.jar 的 db-run 子命令走 JDBC（MariaDB Connector/J，TLS + 会话 UTC），
          root 口令只来自环境变量 DB_ROOT_PASSWORD 或本地不入库文件 onto/conf/db.admin.env。

阶段：
  accounts [--schema onto]   建库 + 建四账号（随机口令注入，USAGE 级）
  tables   [--schema onto]   表级授权（需 13 表 + 1 视图 + 2 过程已建成；可对 onto_test 复用）
  verify   [--schema onto]   验证：SHOW GRANTS 无库级/通配/ALL/DDL；四账号可连；1142 负向
  show-env                   打印脱敏连接信息（不打印口令）

用法：
  python onto/scripts/apply_grants.py accounts
  python onto/scripts/apply_grants.py tables --schema onto_test
  python onto/scripts/apply_grants.py verify
"""
import os
import re
import secrets
import shutil
import stat
import subprocess
import sys
import tempfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))  # onto/
REPO = os.path.dirname(ROOT)
CONF = os.path.join(ROOT, "conf", "db.env")
ADMIN_ENV = os.path.join(ROOT, "conf", "db.admin.env")
SQL_ACCOUNTS = os.path.join(ROOT, "db", "schema", "00-grants.sql")
SQL_TABLES = os.path.join(ROOT, "db", "schema", "00-grants-tables.sql")
APP_JAR = os.path.join(ROOT, "app", "onto_admin.jar")
TARGET_JAR = os.path.join(ROOT, "platform", "onto_admin", "target", "onto_admin-1.0.0.jar")
ACCOUNTS = ["onto_app", "onto_ro", "onto_gov_app", "onto_audit_app"]
ENV_KEYS = {
    "onto_app": "ONTO_APP_PASSWORD",
    "onto_ro": "ONTO_RO_PASSWORD",
    "onto_gov_app": "ONTO_GOV_APP_PASSWORD",
    "onto_audit_app": "ONTO_AUDIT_APP_PASSWORD",
}

# 分库后：业务库只放 VKG 投影的 3 张事实表；其余留平台库。
# t_ext_fact 为动力层外部桩回执（归平台库），bkn_project_test 为历史宽表（用户决定不纳入业务库）。
BIZ_TABLES = ["t_project", "t_event", "t_voucher"]
PLAT_DRIVE_TABLES = ["t_ext_fact", "t_action_log", "bkn_project_test"]
GOV_TABLES = ["t_user_token", "t_query_role", "t_gate_config", "t_authz_scope"]
AUDIT_TABLES = ["t_query_log", "t_audit_head", "t_audit_anchor"]
PLAT_TABLES = PLAT_DRIVE_TABLES + GOV_TABLES + AUDIT_TABLES
ALL_TABLES = BIZ_TABLES + PLAT_TABLES  # 兼容：单库(测试)形态仍含全部 13 表


def load_kv(path):
    out = {}
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if line and not line.startswith("#") and "=" in line:
                    k, v = line.split("=", 1)
                    out[k.strip()] = v.strip()
    return out


def ensure_env():
    """首次生成随机口令写入 db.env（后续复用；不覆盖已有远端连接参数）。"""
    values = load_kv(CONF)
    changed = False
    for acct, key in ENV_KEYS.items():
        if not values.get(key):
            values[key] = secrets.token_urlsafe(24)
            changed = True
    if changed or not os.path.exists(CONF):
        os.makedirs(os.path.dirname(CONF), exist_ok=True)
        host = os.environ.get("DB_HOST") or values.get("DB_HOST") or "47.92.224.221"
        port = os.environ.get("DB_PORT") or values.get("DB_PORT") or "33067"
        name = os.environ.get("DB_NAME") or values.get("DB_NAME") or "onto"
        lines = [
            "# 本地生成，勿入库；由 apply_grants.py 维护。",
            "# 首次生成时间见文件修改时间；口令仅存本文件与远端 MySQL mysql.user。",
        ]
        for key in ENV_KEYS.values():
            lines.append("%s=%s" % (key, values[key]))
        lines += [
            "",
            "DB_URL=jdbc:mariadb://%s:%s/%s?useUnicode=true&characterEncoding=utf8" % (host, port, name),
            "DB_HOST=%s" % host,
            "DB_PORT=%s" % port,
            "DB_NAME=%s" % name,
            "DB_SSL_MODE=trust",
        ]
        with open(CONF, "w", encoding="utf-8", newline="\n") as f:
            f.write("\n".join(lines) + "\n")
        try:
            os.chmod(CONF, stat.S_IRUSR | stat.S_IWUSR)  # 600
        except OSError:
            pass
    return values


def admin_credentials():
    """root 账号：环境变量优先，其次本地不入库 db.admin.env。"""
    user = os.environ.get("DB_ROOT_USER")
    pwd = os.environ.get("DB_ROOT_PASSWORD")
    kv = load_kv(ADMIN_ENV)
    if not user:
        user = kv.get("DB_ROOT_USER") or "root"
    if not pwd:
        pwd = kv.get("DB_ROOT_PASSWORD")
    if not pwd:
        raise SystemExit("缺少 root 口令：请设置环境变量 DB_ROOT_PASSWORD 或创建 onto/conf/db.admin.env")
    return user, pwd


def find_jar():
    for p in (APP_JAR, TARGET_JAR):
        if os.path.isfile(p):
            return p
    raise SystemExit("找不到 onto_admin.jar（先执行 mvn package 并复制到 onto/app/）")


def java_exe():
    exe = shutil.which("java")
    if exe:
        return exe
    default = r"C:\Program Files\Java\jdk-17\bin\java.exe"
    if os.path.isfile(default):
        return default
    raise SystemExit("找不到 java 可执行文件")


def db_run(sql_text, database=None, user=None, password_env=None, sub_env=None):
    """调用 onto_admin db-run，返回 (rc, stdout)。"""
    admin_user, admin_pwd = admin_credentials()
    env = os.environ.copy()
    env["DB_ROOT_USER"] = admin_user
    env["DB_ROOT_PASSWORD"] = admin_pwd
    if sub_env:
        env.update(sub_env)
    jar = find_jar()
    with tempfile.NamedTemporaryFile("w", encoding="utf-8", suffix=".sql", delete=False) as tf:
        tf.write(sql_text)
        sql_file = tf.name
    cmd = [java_exe(), "-Dfile.encoding=UTF-8", "-jar", jar, "db-run", "--file", sql_file]
    if database:
        cmd += ["--database", database]
    if user:
        cmd += ["--user", user]
    if password_env:
        cmd += ["--password-env", password_env]
    try:
        p = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", cwd=REPO, env=env)
        return p.returncode, (p.stdout or "") + (p.stderr or "")
    finally:
        try:
            os.unlink(sql_file)
        except OSError:
            pass


def db_query(sql, database=None, user=None, password_env=None, sub_env=None):
    rc, out = db_run(sql, database=database, user=user, password_env=password_env, sub_env=sub_env)
    lines = [l for l in out.replace("\r\n", "\n").split("\n") if l != ""]
    return rc, lines, out


def render_accounts(env, schema):
    sql = open(SQL_ACCOUNTS, encoding="utf-8").read()
    sql = sql.replace("{{ONTO_SCHEMA}}", schema)
    for acct, key in ENV_KEYS.items():
        sql = sql.replace("{{%s}}" % key, env[key])
    return sql


def render_tables(schema, schema_biz=None):
    """渲染表级授权模板。分库前单库形态：两占位符同指向 schema；分库后分别指向平台库/业务库。"""
    sql = open(SQL_TABLES, encoding="utf-8").read()
    biz = schema_biz or schema
    sql = sql.replace("{{PLAT_SCHEMA}}", schema).replace("{{BIZ_SCHEMA}}", biz)
    sql = sql.replace("{{ONTO_SCHEMA}}", schema)  # 兼容旧模板
    return sql


def phase_accounts(schema):
    env = ensure_env()
    sql = render_accounts(env, schema)
    rc, out = db_run(sql)
    print("[accounts] schema=%s rc=%d" % (schema, rc))
    if out.strip():
        print(out.strip())
    return 0 if rc == 0 else 1


def _tables_present(schema):
    rc, out, raw = db_query(
        "SELECT TABLE_NAME FROM information_schema.TABLES "
        "WHERE TABLE_SCHEMA='%s' AND TABLE_TYPE='BASE TABLE';" % schema)
    if rc != 0:
        return None, raw
    return {x.strip() for x in out if x.strip()}, ""


def phase_tables(schema, schema_biz=None):
    """分库授权：schema=平台库，schema_biz=业务库（缺省同库=单库形态）。"""
    split = bool(schema_biz) and schema_biz != schema
    checks = [(schema, PLAT_TABLES)]
    if split:
        checks.append((schema_biz, BIZ_TABLES))
    for sch, need in checks:
        present, raw = _tables_present(sch)
        if present is None:
            print("[tables] 查询 %s 表清单失败: %s" % (sch, raw.strip()))
            return 1
        missing = [t for t in need if t not in present]
        if missing:
            print("[tables] 前置不满足，%s 缺少表: %s" % (sch, ", ".join(missing)))
            print("[tables] 请先导入对应 schema 的 DDL。未执行任何授权。")
            return 1
    rc2, out2, raw2 = db_query(
        "SELECT ROUTINE_NAME FROM information_schema.ROUTINES "
        "WHERE ROUTINE_SCHEMA='%s' AND ROUTINE_NAME='sp_audit_append';" % schema)
    if rc2 != 0 or "sp_audit_append" not in "\n".join(out2):
        print("[tables] 前置不满足：过程 %s.sp_audit_append 不存在。未执行任何授权。" % schema)
        return 1
    sql = render_tables(schema, schema_biz)
    rc3, out3 = db_run(sql)
    print("[tables] platform=%s biz=%s rc=%d" % (schema, schema_biz or schema, rc3))
    if out3.strip():
        print(out3.strip())
    return 0 if rc3 == 0 else 1


def _grants_of(acct):
    return db_query("SHOW GRANTS FOR '%s'@'%%';" % acct)


def phase_verify(schema):
    env = ensure_env()
    ok = True
    print("[verify] schema=%s ===" % schema)
    print("[verify] === A. SHOW GRANTS 无库级通配/ALL/DDL ===")
    for acct in ACCOUNTS:
        rc, lines, raw = _grants_of(acct)
        if rc != 0:
            print("  %-16s 取授权失败: %s" % (acct, raw.strip()[:120]))
            ok = False
            continue
        bad = []
        for line in lines:
            m = re.search(r"^GRANT\s+(.+?)\s+ON\s+(\S+)\s+TO\s", line, re.I)
            if not m:
                continue
            privs = m.group(1).upper()
            target = m.group(2).replace("`", "")
            if target.endswith(".*") and target != "*.*":
                bad.append("ON %s" % target)
            if "ALL" in privs:
                bad.append("ALL")
            if any(p in privs for p in ("CREATE", "ALTER", "DROP", "TRIGGER", "REFERENCES", "INDEX")):
                bad.append("DDL")
        flag = "OK" if not bad else "FAIL(" + ",".join(sorted(set(bad))) + ")"
        print("  %-16s %s" % (acct, flag))
        if bad:
            ok = False

    print("[verify] === B. 四账号认证可连 ===")
    for acct in ACCOUNTS:
        key = ENV_KEYS[acct]
        rc, lines, raw = db_query("SELECT 1;", user=acct, password_env=key,
                                  sub_env={key: env[key]})
        good = rc == 0 and any(l.strip() == "1" for l in lines)
        print("  %-16s %s" % (acct, "OK" if good else "FAIL(%s)" % raw.strip()[:80]))
        if not good:
            ok = False

    print("[verify] === C. onto_ro 查 t_user_token 期望 1142 ===")
    rc, lines, raw = db_query(
        "SELECT token_jti FROM `%s`.t_user_token LIMIT 1;" % schema,
        user="onto_ro", password_env="ONTO_RO_PASSWORD",
        sub_env={"ONTO_RO_PASSWORD": env["ONTO_RO_PASSWORD"]})
    if rc != 0 and "1142" in raw:
        print("  OK  (ERROR 1142 权限不足)")
    else:
        print("  FAIL rc=%d out=%s" % (rc, raw.strip()[:160]))
        ok = False
    print("[verify] 结论: %s" % ("通过" if ok else "存在未通过项"))
    return 0 if ok else 1


def phase_show_env():
    env = ensure_env()
    print("db.env 路径: %s (存在=%s)" % (CONF, os.path.exists(CONF)))
    print("口令: 已生成则不显示（脚本不打印口令）")
    print("schema=%s host=%s port=%s sslMode=%s" % (
        env.get("DB_NAME", ""), env.get("DB_HOST", ""), env.get("DB_PORT", ""),
        env.get("DB_SSL_MODE", "")))
    print("DB_URL=%s" % (env.get("DB_URL", ""),))


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    phase = sys.argv[1]
    args = sys.argv[2:]
    schema = "onto"
    schema_biz = None
    i = 0
    while i < len(args):
        if args[i] == "--schema" and i + 1 < len(args):
            schema = args[i + 1]
            i += 2
        elif args[i] == "--schema-biz" and i + 1 < len(args):
            schema_biz = args[i + 1]
            i += 2
        else:
            print("未知参数: %s" % args[i])
            return 2
    if not re.match(r"^[A-Za-z0-9_]+$", schema) or (schema_biz and not re.match(r"^[A-Za-z0-9_]+$", schema_biz)):
        print("非法 schema 名: %s / %s" % (schema, schema_biz))
        return 2
    if phase == "accounts":
        return phase_accounts(schema)
    if phase == "tables":
        return phase_tables(schema, schema_biz)
    if phase == "verify":
        return phase_verify(schema)
    if phase == "show-env":
        phase_show_env()
        return 0
    print("未知阶段: %s" % phase)
    return 2


if __name__ == "__main__":
    sys.exit(main())
