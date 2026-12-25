#!/usr/bin/env bash
# T2-2a/b Ontop 5.1.0 endpoint 启动脚本（开发/验证用；Windows 服务化留 T5-1 WinSW）
# 只绑 127.0.0.1:8080（-Dserver.address）；UTF-8 中文路径；口令取自 conf/vkg.properties.local（不入库）
#
# 中文路径规避（design §10/R5 落地，经 T2-2a 实测）：
#   1) Ontop 5.1.0 把盘符 C: 当 URI scheme，报 "Currently only local property files are supported"，
#      故 --properties/--mapping/--ontology 一律传 file:/// 绝对 URI；
#   2) 中文目录被 URL 编码，建立 ASCII junction C:\ontowk → onto 根目录，脚本统一走该别名；
#   3) 绕开 ontop 启动脚本对含空格 JAVA_HOME 的引号缺陷（C:\Program 报错），直接 java -cp 调用。
# 前置：需先以管理员/PowerShell 建 junction：New-Item -ItemType Junction -Path C:\ontowk -Target <onto 绝对路径>
set -e
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ONTOP="$ROOT/runtime/ontop-5.1.0"
# ASCII 别名根（junction C:\ontowk → onto 根目录）。配置路径以 file:/// URI 传入，
# 盘符大写 + 正斜杠；这是 T2-2a 实测唯一可用的形式（C:/ 被当 scheme、中文被编码）。
ALIAS="/c/ontowk"
if [ ! -d "$ALIAS/conf" ]; then
  echo "ERROR: 缺少 ASCII junction $ALIAS，请先创建：New-Item -ItemType Junction -Path C:\\ontowk -Target <onto 绝对路径>" >&2
  exit 1
fi
ONTOP="$ALIAS/runtime/ontop-5.1.0"
# Windows classpath 用分号分隔，通配符需反斜杠转义供 Java 展开
CP="lib\\*;jdbc\\*"
cd "$ONTOP"
exec java -Xmx768m -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai -Dserver.address=127.0.0.1 \
  -cp "$CP" it.unibz.inf.ontop.cli.Ontop endpoint \
  --properties "file:///C:/ontowk/conf/vkg.properties.local" \
  --mapping "file:///C:/ontowk/conf/vkg.obda" \
  --ontology "file:///C:/ontowk/conf/pmg-ontology-v4.ttl" \
  --port 8080 --disable-portal-page
