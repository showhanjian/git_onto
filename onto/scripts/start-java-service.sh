#!/usr/bin/env bash
# T3-8 启动参数固化：所有 Java 服务统一以 UTF-8 + Asia/Shanghai 启动，jar 取自 onto/app/。
# 用法：bash onto/scripts/start-java-service.sh <context-discover|instances-query|action-control|ext-services|mcp-server|admin-cli> [参数...]
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APP_DIR="${ONTO_APP_DIR:-$SCRIPT_DIR/../app}"

if [ $# -lt 1 ]; then
  echo "usage: $0 <service> [args...]" >&2
  echo "services: context-discover instances-query action-control ext-services mcp-server admin-cli" >&2
  exit 2
fi

SVC="$1"; shift
JAR="$APP_DIR/$SVC.jar"
if [ ! -f "$JAR" ]; then
  echo "jar not found: $JAR (先执行 mvn package 并拷入 onto/app/)" >&2
  exit 1
fi

# 固定 JVM 参数：字符集 UTF-8（读写与 stdout/stderr 均显式）+ 时区 Asia/Shanghai
exec java \
  -Dfile.encoding=UTF-8 \
  -Dstdout.encoding=UTF-8 \
  -Dstderr.encoding=UTF-8 \
  -Dsun.stdout.encoding=UTF-8 \
  -Dsun.stderr.encoding=UTF-8 \
  -Duser.timezone=Asia/Shanghai \
  -Xmx512m \
  -jar "$JAR" "$@"
