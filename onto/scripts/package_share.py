#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成「分享包」（仅自有资产：源代码 / 配置模板 / SQL / 脚本 / 文档 / 测试资产）。

第三方依赖发行包（Fuseki、Ontop、JDBC 驱动、WinSW）与编译产物（app/*.jar、app/*.exe）
不随包分发，由目标环境执行 bootstrap.ps1 自行下载、校验与构建。

用法：
  python onto/scripts/package_share.py                        # 输出到 onto/dist/onto-share-<日期>.zip
  python onto/scripts/package_share.py -o D:/share/onto.zip    # 指定输出路径
  python onto/scripts/package_share.py --list                  # 仅列出将打包的文件

安全纪律：
  - 白名单收集，排除 data/、backup/、runtime/、dist/、target/、__pycache__/；
  - 排除含口令的本地文件（conf/db.env、conf/db.admin.env、conf/vkg.properties.local）；
  - 打包前扫描全部文本，若出现 db.env 中的真实口令则中止；
  - conf/onto_def.ttl 的 tdb2:location 在包内替换为 ${ONTO_DATA_DIR} 占位符，
    由目标机 bootstrap.ps1 按本机路径渲染，不泄露本机目录结构。
"""
import argparse
import datetime
import hashlib
import json
import os
import re
import subprocess
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))  # onto/
DIST = os.path.join(ROOT, "dist")

# 依赖清单：与 bootstrap.ps1 保持同源，sha256 取自本机已验证的同版本发行包
DEPENDENCIES = [
    {
        "name": "Apache Jena Fuseki 5.6.0",
        "url": "https://archive.apache.org/dist/jena/binaries/apache-jena-fuseki-5.6.0.tar.gz",
        "sha256": "5833260ae40a4f0dadc92f11510ad836f00ef63f61ea25aabe16d02d697e818d",
        "dest": "runtime/fuseki-5.6.0/apache-jena-fuseki-5.6.0.tar.gz",
        "extract_to": "runtime/fuseki-5.6.0",
    },
    {
        "name": "Ontop CLI 5.1.0",
        "url": "https://github.com/ontop/ontop/releases/download/ontop-5.1.0/ontop-cli-5.1.0.zip",
        "sha256": "c4452b45925a9466740d72bce1925d2d0f674cad16032d243691a4235d4a89d6",
        "dest": "runtime/ontop-5.1.0/ontop-cli-5.1.0.zip",
        "extract_to": "runtime/ontop-5.1.0",
    },
    {
        "name": "MariaDB Connector/J 3.5.11",
        "url": "https://repo1.maven.org/maven2/org/mariadb/jdbc/mariadb-java-client/3.5.11/mariadb-java-client-3.5.11.jar",
        "sha256": "42604178b9e57ec08ee0035079961516f086e455d0141f0b22c6eff29fb2fff4",
        "dest": "runtime/ontop-5.1.0/jdbc/mariadb-java-client-3.5.11.jar",
    },
    {
        "name": "WinSW v2.15.0",
        "url": "https://github.com/winsw/winsw/releases/download/v2.15.0/WinSW-x64.exe",
        "sha256": "224bc2a25e9a7897cd465fa77e1e042d8fe317e48ab45c6f8ae1f15452f8f99a",
        "dest": "app/WinSW-x64.exe",
        "copy_as": [
            "app/Fuseki.exe", "app/Ontop.exe", "app/onto_connectors.exe",
            "app/onto_actions.exe", "app/onto_instances.exe", "app/onto_context.exe",
        ],
    },
]

# 白名单目录（相对 onto/）
INCLUDE_DIRS = ("platform", "conf", "db", "scripts", "docs", "tests")
# app/ 仅收 WinSW 服务定义 XML（文本）；jar/exe 不随包分发
INCLUDE_APP_FILES = (
    "Fuseki.xml", "Ontop.xml", "onto_connectors.xml",
    "onto_actions.xml", "onto_instances.xml", "onto_context.xml",
)
# 明确排除的本地口令/渲染产物
EXCLUDE_FILES = {
    "conf/db.env", "conf/db.admin.env", "conf/vkg.properties.local",
    "app/onto_mcp.jar.sha256",
}
EXCLUDE_DIR_NAMES = {"target", "__pycache__", ".git", "dist", ".cache"}
BINARY_EXTS = {".jar", ".exe", ".zip", ".tar", ".gz", ".class", ".pyc", ".dll", ".so"}

TEXT_EXTS = {".java", ".py", ".ps1", ".sh", ".xml", ".json", ".md", ".html",
             ".ttl", ".obda", ".rq", ".properties", ".sql", ".example", ".txt", ".yml", ".yaml"}


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def git_rev() -> str:
    try:
        return subprocess.check_output(
            ["git", "rev-parse", "--short", "HEAD"], cwd=ROOT, stderr=subprocess.DEVNULL
        ).decode("utf-8", "ignore").strip()
    except Exception:
        return "unknown"


def collect() -> list:
    files = []
    for base in INCLUDE_DIRS:
        top = os.path.join(ROOT, base)
        if not os.path.isdir(top):
            raise SystemExit("ERROR: 缺少目录 %s" % top)
        for dp, dn, fn in os.walk(top):
            dn[:] = sorted(d for d in dn if d not in EXCLUDE_DIR_NAMES)
            for f in sorted(fn):
                rel = os.path.relpath(os.path.join(dp, f), ROOT).replace("\\", "/")
                if rel in EXCLUDE_FILES:
                    continue
                ext = os.path.splitext(f)[1].lower()
                if ext in BINARY_EXTS:
                    print("SKIP binary: %s" % rel, file=sys.stderr)
                    continue
                files.append(rel)
    for f in INCLUDE_APP_FILES:
        rel = "app/" + f
        if not os.path.isfile(os.path.join(ROOT, rel)):
            raise SystemExit("ERROR: 缺少 WinSW 服务定义 %s" % rel)
        files.append(rel)
    return sorted(files)


def load_secret_values() -> list:
    secrets = []
    for name in ("conf/db.env", "conf/db.admin.env"):
        p = os.path.join(ROOT, name)
        if not os.path.isfile(p):
            continue
        with open(p, encoding="utf-8", errors="ignore") as f:
            for line in f:
                line = line.strip()
                if not line or line.startswith("#") or "=" not in line:
                    continue
                k, v = line.split("=", 1)
                if any(t in k.upper() for t in ("PASSWORD", "PWD", "SECRET", "TOKEN")):
                    v = v.strip()
                    if len(v) >= 6:
                        secrets.append((name, k, v))
    return secrets


def render_for_share(rel: str, data: bytes, secrets: list) -> bytes:
    # 1) 口令泄漏检查（含本机 db.env 中的真实口令、真实 jdbc.password 赋值）
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError:
        if os.path.splitext(rel)[1].lower() in TEXT_EXTS:
            raise SystemExit("ERROR: 文本文件非 UTF-8 编码：%s" % rel)
        return data
    for src, key, val in secrets:
        if val in text:
            raise SystemExit("ERROR: 口令泄漏阻断：%s 中出现 %s 的 %s 值" % (rel, src, key))
    if rel == "conf/vkg.properties":
        for line in text.splitlines():
            if line.startswith("jdbc.password=") and "${" not in line:
                raise SystemExit("ERROR: conf/vkg.properties 含明文 jdbc.password")
    # 2) 模板化本机绝对路径
    if rel == "conf/onto_def.ttl":
        text, n = re.subn(r'tdb2:location\s+"[^"]*"\s*;',
                          'tdb2:location "${ONTO_DATA_DIR}" ;', text, count=1)
        if n != 1:
            raise SystemExit("ERROR: 未能模板化 conf/onto_def.ttl 的 tdb2:location")
        return text.encode("utf-8")
    return data


def main(argv) -> int:
    ap = argparse.ArgumentParser(description="生成 onto 平台分享包（不含二进制依赖与编译产物）")
    ap.add_argument("-o", "--out", default="", help="输出 zip 路径（默认 onto/dist/onto-share-<日期>.zip）")
    ap.add_argument("--list", action="store_true", help="仅列出将打包的文件，不生成 zip")
    args = ap.parse_args(argv[1:])

    files = collect()
    secrets = load_secret_values()
    if args.list:
        for f in files:
            print(f)
        print("TOTAL %d files" % len(files))
        return 0

    date = datetime.date.today().strftime("%Y%m%d")
    out = args.out or os.path.join(DIST, "onto-share-%s.zip" % date)
    out = os.path.abspath(out)
    os.makedirs(os.path.dirname(out), exist_ok=True)

    entries = []
    with zipfile.ZipFile(out, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for rel in files:
            src = os.path.join(ROOT, rel)
            with open(src, "rb") as f:
                data = f.read()
            data = render_for_share(rel, data, secrets)
            arc = "onto/" + rel
            zi = zipfile.ZipInfo(arc, date_time=(2026, 1, 1, 0, 0, 0))
            zi.compress_type = zipfile.ZIP_DEFLATED
            zi.external_attr = 0o644 << 16
            zf.writestr(zi, data)
            entries.append({"path": rel, "bytes": len(data), "sha256": sha256_bytes(data)})

        manifest = {
            "package": "onto-share",
            "generated_at": datetime.datetime.now().astimezone().isoformat(timespec="seconds"),
            "source_git_rev": git_rev(),
            "root_in_zip": "onto/",
            "entry_point": "powershell -ExecutionPolicy Bypass -File onto\\scripts\\bootstrap.ps1",
            "authoritative_doc": "onto/docs/操作本体·详细设计.html",
            "file_count": len(entries),
            "total_bytes": sum(e["bytes"] for e in entries),
            "files": entries,
            "dependencies": DEPENDENCIES,
            "excluded": [
                "runtime/（第三方发行包，由 bootstrap.ps1 下载并校验）",
                "app/*.jar、app/*.exe（由 mvn package 与 WinSW 发行包生成）",
                "data/、backup/、platform/*/target/、dist/、.cache/（运行期/构建缓存）",
                "conf/db.env、conf/db.admin.env、conf/vkg.properties.local（本地口令与渲染产物）",
            ],
        }
        zi = zipfile.ZipInfo("onto/MANIFEST.json", date_time=(2026, 1, 1, 0, 0, 0))
        zi.compress_type = zipfile.ZIP_DEFLATED
        zf.writestr(zi, json.dumps(manifest, ensure_ascii=False, indent=2).encode("utf-8"))

    with open(out, "rb") as f:
        digest = sha256_bytes(f.read())
    with open(out + ".sha256", "w", encoding="utf-8", newline="\n") as f:
        f.write("%s  %s\n" % (digest, os.path.basename(out)))
    print("OK: %s" % out)
    print("    files=%d  size=%d bytes  sha256=%s" % (len(entries) + 1, os.path.getsize(out), digest))
    print("    %s.sha256" % out)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
