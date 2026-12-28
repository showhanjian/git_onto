#!/usr/bin/env bash
# T2-1a Fuseki 5.3.0 启动脚本（开发/验证用；Windows 服务化留 T5-1 WinSW）
# 只绑 127.0.0.1:3030（--localhost）；UTF-8 中文路径；配置外置 conf/onto_def.ttl
# 直接调用 fuseki-server.jar 中的 FusekiServerCmd，绕开 fuseki 启动脚本对中文路径的 log4j2 URL 解析缺陷。
set -e
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
FUSEKI="$ROOT/runtime/fuseki-5.3.0/apache-jena-fuseki-5.3.0"
CONFIG="$ROOT/conf/onto_def.ttl"
FUSEKI_BASE="$ROOT/runtime/fuseki-5.3.0/run" \
exec java -Xmx512m -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai \
  -cp "$FUSEKI/fuseki-server.jar" org.apache.jena.fuseki.main.cmds.FusekiServerCmd \
  --config="$CONFIG" --port 3030 --localhost
