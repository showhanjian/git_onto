#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T1-4 vkg.properties 口令渲染：从 conf/db.env 读取 ONTO_RO_PASSWORD，
替换 conf/vkg.properties 中的 ${ONTO_RO_PASSWORD} 占位符，输出 conf/vkg.properties.local。

- 入库的 vkg.properties 只含占位符，不含真实口令。
- 渲染结果 vkg.properties.local 不入库（.gitignore 排除），供 Ontop 启动时 -P 指向。
- Ontop 5.1.0 启动示例：ontop endpoint -p conf/vkg.properties.local -m conf/vkg.obda -o conf/vkg-onto.ttl --port 8080
用法：python onto/scripts/render_vkg_properties.py
"""
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CONF = os.path.join(ROOT, "conf")
SRC = os.path.join(CONF, "vkg.properties")
DST = os.path.join(CONF, "vkg.properties.local")
ENV = os.path.join(CONF, "db.env")


def load_env(path: str) -> dict:
    out = {}
    with open(path, "r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            k, v = line.split("=", 1)
            out[k.strip()] = v.strip()
    return out


def main() -> int:
    if not os.path.exists(ENV):
        print(f"ERROR: 缺少口令文件 {ENV}（由 apply_grants.py 生成）", file=sys.stderr)
        return 1
    pwd = load_env(ENV).get("ONTO_RO_PASSWORD", "")
    if not pwd:
        print("ERROR: db.env 中 ONTO_RO_PASSWORD 为空", file=sys.stderr)
        return 1
    with open(SRC, "r", encoding="utf-8") as f:
        text = f.read()
    if "jdbc.password=${ONTO_RO_PASSWORD}" not in text:
        print("ERROR: vkg.properties 的 jdbc.password 行缺少 ${ONTO_RO_PASSWORD} 占位符", file=sys.stderr)
        return 1
    # 只替换 jdbc.password= 行，避免注释中的占位符说明被写入真实口令（防泄漏）
    lines = []
    for line in text.splitlines(keepends=True):
        if line.startswith("jdbc.password="):
            line = line.replace("${ONTO_RO_PASSWORD}", pwd)
        lines.append(line)
    text = "".join(lines)
    with open(DST, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)
    # 权限：Windows 无 chmod 600 语义，靠 .gitignore 保证不入库
    print(f"OK: 已渲染 {DST}（口令来自 db.env，不入库）")
    # 输出非敏感的确认行（不打印口令）
    for line in text.splitlines():
        if line.startswith("jdbc.user=") or line.startswith("jdbc.url=") or line.startswith("jdbc.driver="):
            print("  " + line)
    return 0


if __name__ == "__main__":
    sys.exit(main())
