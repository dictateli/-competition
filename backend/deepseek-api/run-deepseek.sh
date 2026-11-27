#!/usr/bin/env sh
set -eu
DIR="$(cd "$(dirname "$0")" && pwd)"
if [ -f "$DIR/.env" ]; then
  set -a
  . "$DIR/.env"
  set +a
fi
if [ -z "${DEEPSEEK_API_KEY:-}" ]; then
  echo "DEEPSEEK_API_KEY is empty. Copy .env.example to .env first." >&2
  exit 1
fi
export HELIU_AI_PROVIDER=deepseek
export DEEPSEEK_MODEL="${DEEPSEEK_MODEL:-deepseek-chat}"
export DEEPSEEK_BASE_URL="${DEEPSEEK_BASE_URL:-https://api.deepseek.com}"
cd "$DIR"
# 优先使用离线包自带的 JDK 17，与 dist/run.sh 保持一致，避免依赖系统安装的 Java。
if [ -x "$DIR/../dist/jdk-17/bin/java" ]; then
  JAVA_CMD="$DIR/../dist/jdk-17/bin/java"
else
  JAVA_CMD="java"
fi
exec "$JAVA_CMD" -jar "$DIR/../dist/app.jar" --heliu.seed-demo-data=false --spring.config.additional-location=optional:file:./config/ "$@"

