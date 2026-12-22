#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Ontop vkg.properties 渲染（N2）：从 conf/db.env（+ 可选 --env-file 覆盖）读取连接参数与
ONTO_RO_PASSWORD，替换 conf/vkg.properties 中占位符，输出 conf/vkg.properties.local。

占位符：${DB_HOST} ${DB_PORT} ${DB_NAME} ${DB_SSL_MODE} ${ONTO_RO_PASSWORD}
- 入库模板只含占位符，不含真实口令。
- 渲染结果 vkg.properties.local 不入库（.gitignore 排除）。
- 支持测试 profile：--env-file onto/conf/db.test.env 只覆盖 DB_NAME_BIZ=onto_test（测试库单库合一）。
用法：
  python onto/scripts/render_vkg_properties.py
  python onto/scripts/render_vkg_properties.py --env-file onto/conf/db.test.env
  python onto/scripts/render_vkg_properties.py --out <path>
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CONF = os.path.join(ROOT, "conf")
SRC = os.path.join(CONF, "vkg.properties")
DST = os.path.join(CONF, "vkg.properties.local")
ENV = os.path.join(CONF, "db.env")
PLACEHOLDERS = ("DB_HOST", "DB_PORT", "DB_NAME_BIZ", "DB_SSL_MODE", "ONTO_RO_PASSWORD")


def load_env(path: str) -> dict:
    out = {}
    if not os.path.exists(path):
        return out
    with open(path, "r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            k, v = line.split("=", 1)
            out[k.strip()] = v.strip()
    return out


def main(argv) -> int:
    overlay = None
    dst = DST
    i = 1
    while i < len(argv):
        a = argv[i]
        if a == "--env-file" and i + 1 < len(argv):
            overlay = argv[i + 1]
            i += 2
        elif a == "--out" and i + 1 < len(argv):
            dst = argv[i + 1]
            i += 2
        else:
            print("未知参数: %s" % a, file=sys.stderr)
            return 2
    if not os.path.exists(ENV):
        print("ERROR: 缺少口令文件 %s（由 apply_grants.py 生成）" % ENV, file=sys.stderr)
        return 1
    vals = load_env(ENV)
    if overlay:
        vals.update(load_env(overlay))
    vals.setdefault("DB_SSL_MODE", "trust")
    # 业务库名缺省回落 DB_NAME（未分库的单库形态）
    if not vals.get("DB_NAME_BIZ"):
        vals["DB_NAME_BIZ"] = vals.get("DB_NAME", "onto")
    for key in PLACEHOLDERS:
        if not vals.get(key):
            print("ERROR: 缺少配置项 %s（conf/db.env 或覆盖文件）" % key, file=sys.stderr)
            return 1
    with open(SRC, "r", encoding="utf-8") as f:
        text = f.read()
    out_lines = []
    for line in text.splitlines(keepends=True):
        if line.lstrip().startswith("#"):
            out_lines.append(line)
            continue
        for key in PLACEHOLDERS:
            line = line.replace("${%s}" % key, vals[key])
        out_lines.append(line)
    rendered = "".join(out_lines)
    unresolved = re.findall(r"\$\{[A-Za-z0-9_]+\}", "\n".join(
        l for l in rendered.splitlines() if not l.lstrip().startswith("#")))
    if unresolved:
        print("ERROR: 存在未替换占位符: %s" % ", ".join(sorted(set(unresolved))), file=sys.stderr)
        return 1
    with open(dst, "w", encoding="utf-8", newline="\n") as f:
        f.write(rendered)
    print("OK: 已渲染 %s（口令来自 db.env，不入库）" % dst)
    for line in rendered.splitlines():
        if line.startswith("jdbc.user=") or line.startswith("jdbc.url=") or line.startswith("jdbc.driver="):
            print("  " + line)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
