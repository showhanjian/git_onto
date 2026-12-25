#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""双账号建库授权执行器（幂等；目标为远端 MySQL 5.7，不依赖本地 docker 容器）。

账号收敛为两个（见 db/schema/00-grants.sql 与 00-grants-tables.sql）：
  onto_app  平台库 onto：库级访问权（SELECT/INSERT/UPDATE/DELETE/EXECUTE），无业务库授权
  pmg_app   业务库 pmg ：t_project / t_event / t_voucher 三表读写，无平台库授权
旧账号 onto_ro / onto_gov_app / onto_audit_app 已退役，accounts 阶段 DROP。

执行通道：统一经 onto_admin.jar 的 db-run 子命令走 JDBC（MariaDB Connector/J，TLS + 会话 UTC），
          root 口令只来自环境变量 DB_ROOT_PASSWORD 或本地不入库文件 onto/conf/db.admin.env。

阶段：
  accounts [--schema onto]   建库 + 建两账号（随机口令注入，USAGE 级）；重置授权并 DROP 旧账号
  tables   [--schema onto] [--schema-biz pmg]
                             授权：onto_app 平台库库级访问权；pmg_app 业务库三表读写
                             （业务库默认取 db.env 的 DB_NAME_BIZ）
  verify   [--schema onto] [--schema-biz pmg]
                             验证：授权面（onto_app 仅平台库库级 / pmg_app 仅业务三表）、
                             两账号可连、跨库访问被拒、各自正向访问通过
  show-env                   打印脱敏连接信息（不打印口令）

用法：
  python onto/scripts/apply_grants.py accounts
  python onto/scripts/apply_grants.py tables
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
ACCOUNTS = ["onto_app", "pmg_app"]
ENV_KEYS = {
    "onto_app": "ONTO_APP_PASSWORD",
    "pmg_app": "PMG_APP_PASSWORD",
}

# 平台库 onto 收敛为 3 表：运行依赖 2 表 + 统一留痕 t_audit_log；业务库 pmg 为 VKG 投影 3 表（权威源）
BIZ_TABLES = ["t_project", "t_event", "t_voucher"]
PLAT_TABLES = ["t_user_token", "t_gate_config", "t_audit_log"]
ALL_TABLES = BIZ_TABLES + PLAT_TABLES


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
        biz = os.environ.get("DB_NAME_BIZ") or values.get("DB_NAME_BIZ") or "pmg"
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
            "DB_NAME_BIZ=%s" % biz,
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
    """渲染授权模板：onto_app 平台库库级访问权 + pmg_app 业务库三表读写。"""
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
    """分库授权：schema=平台库 onto，schema_biz=业务库 pmg。"""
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
        "WHERE ROUTINE_SCHEMA='%s' AND ROUTINE_NAME='sp_event_append';" % schema)
    if rc2 != 0 or "sp_event_append" not in "\n".join(out2):
        print("[tables] 前置不满足：过程 %s.sp_event_append 不存在。未执行任何授权。" % schema)
        return 1
    sql = render_tables(schema, schema_biz)
    rc3, out3 = db_run(sql)
    print("[tables] platform=%s biz=%s rc=%d" % (schema, schema_biz or schema, rc3))
    if out3.strip():
        print(out3.strip())
    return 0 if rc3 == 0 else 1


def _grants_of(acct):
    return db_query("SHOW GRANTS FOR '%s'@'%%';" % acct)


def _grants_parsed(acct):
    """返回 [(privs_upper, target_without_backticks)]；失败返回 (None, raw)。"""
    rc, lines, raw = _grants_of(acct)
    if rc != 0:
        return None, raw
    out = []
    for line in lines:
        m = re.search(r"^GRANT\s+(.+?)\s+ON\s+(\S+)\s+TO\s", line, re.I)
        if m:
            out.append((m.group(1).upper(), m.group(2).replace("`", "")))
    return out, ""


def phase_verify(schema, schema_biz=None):
    env = ensure_env()
    biz = schema_biz or load_kv(CONF).get("DB_NAME_BIZ") or "pmg"
    ok = True
    print("[verify] platform=%s biz=%s ===" % (schema, biz))

    print("[verify] === A. 授权面：onto_app 仅 %s 库级访问权；pmg_app 仅 %s 三表 ===" % (schema, biz))
    for acct in ACCOUNTS:
        grants, raw = _grants_parsed(acct)
        if grants is None:
            print("  %-10s 取授权失败: %s" % (acct, raw.strip()[:120]))
            ok = False
            continue
        bad = []
        has_db = False
        biz_hits = set()
        for privs, target in grants:
            if "ALL" in privs or any(p in privs for p in ("CREATE", "ALTER", "DROP", "TRIGGER", "REFERENCES", "INDEX")):
                bad.append("ALL/DDL")
            if target == "*.*":
                continue
            if acct == "onto_app":
                if target == schema + ".*":
                    if "EXECUTE" in privs:
                        has_db = True
                    else:
                        bad.append("缺 EXECUTE")
                else:
                    bad.append("越界 " + target)
            else:  # pmg_app
                if target.endswith(".*"):
                    bad.append("库级授权 " + target)
                elif target.startswith(biz + ".") and target.split(".", 1)[1] in BIZ_TABLES:
                    biz_hits.add(target.split(".", 1)[1])
                else:
                    bad.append("越界 " + target)
        if acct == "onto_app" and not has_db:
            bad.append("missing ON %s.*" % schema)
        if acct != "onto_app" and biz_hits != set(BIZ_TABLES):
            bad.append("业务表授权不全 %s" % sorted(set(BIZ_TABLES) - biz_hits))
        flag = "OK" if not bad else "FAIL(" + ",".join(sorted(set(bad))) + ")"
        print("  %-10s %s" % (acct, flag))
        if bad:
            ok = False

    print("[verify] === B. 两账号认证可连 ===")
    for acct in ACCOUNTS:
        key = ENV_KEYS[acct]
        rc, lines, raw = db_query("SELECT 1;", user=acct, password_env=key, sub_env={key: env[key]})
        good = rc == 0 and any(l.strip() == "1" for l in lines)
        print("  %-10s %s" % (acct, "OK" if good else "FAIL(%s)" % raw.strip()[:80]))
        if not good:
            ok = False

    onto_env = {"ONTO_APP_PASSWORD": env["ONTO_APP_PASSWORD"]}
    pmg_env = {"PMG_APP_PASSWORD": env["PMG_APP_PASSWORD"]}

    print("[verify] === C. 边界：onto_app 访问业务库被拒；pmg_app 访问平台库被拒 ===")
    rc, lines, raw = db_query(
        ("SELECT COUNT(*) FROM `%s`.t_project;") % biz,
        user="onto_app", password_env="ONTO_APP_PASSWORD", sub_env=onto_env)
    if rc != 0 and any(c in raw for c in ("1142", "1044")):
        print("  OK  onto_app 访问 %s.t_project 被拒" % biz)
    else:
        print("  FAIL onto_app 可访问业务库 rc=%d out=%s" % (rc, raw.strip()[:160]))
        ok = False
    rc, lines, raw = db_query(
        ("SELECT COUNT(*) FROM `%s`.t_audit_log;") % schema,
        user="pmg_app", password_env="PMG_APP_PASSWORD", sub_env=pmg_env)
    if rc != 0 and any(c in raw for c in ("1142", "1044")):
        print("  OK  pmg_app 访问 %s.t_audit_log 被拒" % schema)
    else:
        print("  FAIL pmg_app 可访问平台库 rc=%d out=%s" % (rc, raw.strip()[:160]))
        ok = False

    print("[verify] === D. onto_app 平台库正向：读留痕/令牌/闸门配置 ===")
    rc, lines, raw = db_query(
        "SELECT (SELECT COUNT(*) FROM t_audit_log), (SELECT COUNT(*) FROM t_user_token), "
        "(SELECT COUNT(*) FROM t_gate_config);",
        database=schema, user="onto_app", password_env="ONTO_APP_PASSWORD", sub_env=onto_env)
    if rc == 0 and lines:
        print("  OK  t_audit_log/t_user_token/t_gate_config 可读（%s）" % lines[0])
    else:
        print("  FAIL 读平台库 rc=%d out=%s" % (rc, raw.strip()[:160]))
        ok = False

    print("[verify] === E. pmg_app 业务库正向：三表可读、可写（no-op UPDATE）===")
    rc, lines, raw = db_query(
        ("SELECT (SELECT COUNT(*) FROM `%s`.t_project), (SELECT COUNT(*) FROM `%s`.t_event), "
         "(SELECT COUNT(*) FROM `%s`.t_voucher);") % (biz, biz, biz),
        user="pmg_app", password_env="PMG_APP_PASSWORD", sub_env=pmg_env)
    if rc == 0 and lines:
        print("  OK  可读 %s.t_project/t_event/t_voucher（t_project=%s）" % (biz, lines[0].split("\t")[0]))
    else:
        print("  FAIL 读业务表 rc=%d out=%s" % (rc, raw.strip()[:160]))
        ok = False
    rc, lines, raw = db_query(
        "UPDATE `%s`.t_project SET project_name=project_name WHERE 1=0;" % biz,
        user="pmg_app", password_env="PMG_APP_PASSWORD", sub_env=pmg_env)
    if rc == 0:
        print("  OK  可写业务表（no-op UPDATE 通过）")
    else:
        print("  FAIL 写业务表 rc=%d out=%s" % (rc, raw.strip()[:160]))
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
    if not schema_biz:
        schema_biz = load_kv(CONF).get("DB_NAME_BIZ") or "pmg"
    if not re.match(r"^[A-Za-z0-9_]+$", schema) or (schema_biz and not re.match(r"^[A-Za-z0-9_]+$", schema_biz)):
        print("非法 schema 名: %s / %s" % (schema, schema_biz))
        return 2
    if phase == "accounts":
        return phase_accounts(schema)
    if phase == "tables":
        return phase_tables(schema, schema_biz)
    if phase == "verify":
        return phase_verify(schema, schema_biz)
    if phase == "show-env":
        phase_show_env()
        return 0
    print("未知阶段: %s" % phase)
    return 2


if __name__ == "__main__":
    sys.exit(main())
