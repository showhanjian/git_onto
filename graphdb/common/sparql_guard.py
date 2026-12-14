# -*- coding: utf-8 -*-
"""SPARQL 形态判定（T1 / T2 共用）

只做「能不能安全执行」的形状判断，不解析语法、不做谓词白名单：
    analyze(sparql)            → (ok, code, detail)；code ∈ query_empty / query_not_single / query_not_select
    ensure_limit(sparql, n)    → 未写 LIMIT 时补默认上限

分句算法：先把注释清掉、把字面量与 IRI 的内容抹成空格（保留分隔符），再按顶层
分号切分。这样三元组谓宾的 `;`、`separator=";"`、`<http://x/a;b#>` 都不会被误判。
"""

import re

PREFIX_DECL = re.compile(
    r"(?is)^\s*(?:PREFIX\s+[A-Za-z_][\w.-]*:\s*<[^>]*>|BASE\s*<[^>]*>)\s*")


def blank(s):
    """清空注释、抹掉字符串与 IRI 的内容，保留分隔符。"""
    out = []
    i, n = 0, len(s)
    while i < n:
        c = s[i]
        if c == "#":                                    # 注释到行尾
            j = s.find("\n", i)
            if j < 0:
                break
            i = j
            continue
        if s[i:i + 3] in ('"""', "'''"):                # 三引号字面量
            q = s[i:i + 3]
            j = s.find(q, i + 3)
            j = n if j < 0 else j + 3
            out.append(q + " " * max(0, j - i - 6) + q)
            i = j
            continue
        if c in ('"', "'"):                             # 单行字面量
            j = i + 1
            while j < n:
                if s[j] == "\\":
                    j += 2
                    continue
                if s[j] == c:
                    break
                j += 1
            out.append(c + " " * max(0, j - i - 1) + c)
            i = j + 1
            continue
        if c == "<" and i + 1 < n and s[i + 1] not in ("=", " "):
            j = s.find(">", i + 1)
            if j > 0 and "\n" not in s[i:j]:            # IRI
                out.append("<" + " " * (j - i - 1) + ">")
                i = j + 1
                continue
        out.append(c)
        i += 1
    return "".join(out)


def statements(blanked):
    """按顶层 ';' 分句（花括号/圆括号内的 ';' 不算分句）。"""
    parts, depth, cur = [], 0, []
    for c in blanked:
        if c in "{(":
            depth += 1
        elif c in "})":
            depth = max(0, depth - 1)
        if c == ";" and depth == 0:
            parts.append("".join(cur))
            cur = []
            continue
        cur.append(c)
    parts.append("".join(cur))
    return [p.strip() for p in parts if p.strip()]


def first_keyword(stmt):
    s = stmt
    while True:
        m = PREFIX_DECL.match(s)
        if not m:
            break
        s = s[m.end():]
    m = re.match(r"[A-Za-z]+", s)
    return m.group(0).upper() if m else ""


def analyze(sparql):
    """返回 (ok, code, detail)；code 为 None 表示放行。"""
    if not sparql or not str(sparql).strip():
        return False, "query_empty", "sparql 为空"
    parts = statements(blank(sparql if isinstance(sparql, str) else str(sparql)))
    if not parts:
        return False, "query_empty", "sparql 为空（仅注释）"
    if len(parts) > 1:
        return False, "query_not_single", "检出 %d 条语句，只接受 1 条" % len(parts)
    kw = first_keyword(parts[0])
    if kw != "SELECT":
        return False, "query_not_select", "首关键字为 %s，只接受 SELECT" % (kw or "（空）")
    return True, None, None


def has_limit(sparql):
    return bool(re.search(r"\bLIMIT\s+\d+", blank(sparql), re.I))


def ensure_limit(sparql, n):
    """未写 LIMIT 时补默认上限；已写则原样返回（不动调用方给的上限）。"""
    q = (sparql or "").rstrip()
    if q.endswith(";"):
        q = q[:-1].rstrip()
    if has_limit(q):
        return q
    return q + "\nLIMIT %d" % int(n)
