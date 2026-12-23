#!/usr/bin/env bash
# T2-1a Fuseki 5.6.0 启动脚本（开发/验证用；Windows 服务化留 T5-1 WinSW）
# 只绑 127.0.0.1:3030（--localhost）；UTF-8 中文路径；配置外置 conf/onto_def.ttl
# LOGGING 置空：绕开 fuseki 启动脚本对中文路径 log4j2.properties 的 URL 解析缺陷（unknown protocol: d），
#   改用 log4j2 内置默认配置；日志功能不受影响。
set -e
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
FUSEKI="$ROOT/runtime/fuseki-5.6.0/apache-jena-fuseki-5.6.0"
CONFIG="$ROOT/conf/onto_def.ttl"
LOGGING="" \
FUSEKI_BASE="$ROOT/runtime/fuseki-5.6.0/run" \
JVM_ARGS="-Xmx512m -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai" \
exec "$FUSEKI/fuseki-server" --config="$CONFIG" --port 3030 --localhost
