# -*- coding: utf-8 -*-
"""身份解析（T2 / T3 共用）：令牌 → 用户 + 角色

一条原则：**角色只从令牌解析，绝不接受请求体自报。**
    · 请求体里的 `roles` 一律忽略（旧口径），只认 `tokenJti`
    · 令牌查不到 / 已停用 → 401 `unauthorized`
    · 令牌与请求体里的 operatorId 不一致 → 401 `unauthorized`（防冒名）
    · 治理库不可用 → 503 `dependency_unavailable`

本模块只说「谁」，不说「能不能」：
    能不能做某动作 = 本体 ODRL 策略（T3 的 gate.authorize）
    能不能查实例   = 本体 A-14 的 permission（T2 的 access 判定）
角色是否合法也交给上面两处：一个不在本体 RoleValue 里的角色名，任何策略都不会
命中，自然被拒——本模块不维护角色白名单，避免判定出现第二个副本。

数据源：`pmg_gov.t_user_token`（user_id / display_name / role / org_code / token_jti /
status），以 `pmg_gov_app` 只读账号访问，不使用 root。

环境变量：
    PMG_MYSQL_CONTAINER  default pmg-mysql
"""

import os
import subprocess

CONTAINER = os.environ.get("PMG_MYSQL_CONTAINER", "pmg-mysql")
GOV_DB = os.environ.get("PMG_GOV_DB", "pmg_gov")
GOV_USER = os.environ.get("PMG_GOV_USER", "pmg_gov_app")
GOV_PWD = os.environ.get("PMG_GOV_PWD", "pmg_gov_2026")


class IdentityError(Exception):
    """携带 HTTP 语义的身份错误。status: 401 / 503"""

    def __init__(self, code, detail, status=401):
        self.code, self.detail, self.status = code, detail, status
        super().__init__("%s: %s" % (code, detail))

    def payload(self):
        return {"status": "rejected", "code": self.code, "detail": self.detail}


def _sql(stmt, timeout=20):
    """以治理只读账号执行一条 SQL，返回 (rows, err)。"""
    cmd = ["docker", "exec", "-i", "-e", "MYSQL_PWD=" + GOV_PWD, CONTAINER,
           "mariadb", "-u" + GOV_USER, "--default-character-set=utf8mb4",
           "-N", "-B", "-D", GOV_DB]
    try:
        p = subprocess.run(cmd, input=stmt, capture_output=True, text=True,
                           encoding="utf-8", timeout=timeout)
    except subprocess.TimeoutExpired:
        return None, "sql_timeout"
    except OSError as e:
        return None, str(e)
    if p.returncode != 0:
        return None, (p.stderr or "").strip()
    return [line.split("\t") for line in p.stdout.splitlines() if line != ""], None


def _lit(s):
    """文本统一走 HEX，避免引号/换行/中文转义问题。"""
    if s is None:
        return "NULL"
    return "CONVERT(UNHEX('%s') USING utf8mb4)" % str(s).encode("utf-8").hex()


def resolve(token_jti, operator_id=None):
    """按令牌解析主体；返回 {userId, name, role, org, tokenJti}。

    抛 IdentityError：401 unauthorized / 503 dependency_unavailable。
    """
    if not token_jti:
        raise IdentityError("unauthorized", "缺少 tokenJti：角色只由令牌解析，不接受请求体 roles")

    stmt = ("SELECT user_id, display_name, role, org_code FROM t_user_token "
            "WHERE token_jti=%s AND status='active';" % _lit(token_jti))
    rows, err = _sql(stmt)
    if err:
        raise IdentityError("dependency_unavailable", "治理库不可用: " + err[:160], 503)
    if not rows:
        raise IdentityError("unauthorized", "令牌无效或已停用")

    user_id, name, role, org = rows[0]
    if operator_id and operator_id != user_id:
        raise IdentityError("unauthorized",
                            "令牌与操作者不一致：令牌属 %s，请求自称 %s" % (user_id, operator_id))
    return {"userId": user_id, "name": name, "role": role, "org": org,
            "tokenJti": token_jti}


def token_of_role(role):
    """仅供本地用例/演示：取该角色第一个 active 令牌（真实环境无此函数用途）。"""
    rows, err = _sql("SELECT token_jti FROM t_user_token WHERE role=%s AND status='active' "
                     "ORDER BY user_id LIMIT 1;" % _lit(role))
    if err or not rows:
        return None
    return rows[0][0]
