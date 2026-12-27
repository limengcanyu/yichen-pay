#!/usr/bin/env bash
# 镜像冒烟（ADR 0194）：把构建产物真的起起来，再跑一遍 scripts/e2e.sh。
#
# 用法：
#   bash scripts/smoke.sh                              # 用默认镜像 yichen-pay:ci（CI 里就是这个）
#   APP_IMAGE=yichen-pay:local PORT=18080 bash scripts/smoke.sh
#
# 只创建/清理 yichen-pay-smoke-{db,app,net} 三个对象，清理一律按精确名；
# 绝不按全机级过滤（如 `docker rm -f $(docker ps -aq …)`）动别的项目的容器。
set -uo pipefail

APP_IMAGE="${APP_IMAGE:-yichen-pay:ci}"
# 与 docker-compose.yml 同一个 pinned digest：升级 PostgreSQL 时两处一起改
PG_IMAGE="${PG_IMAGE:-postgres:16-alpine@sha256:f2f98726820d0342055351c6e9d36e705f5bfffb3dd53ff556325114b08afb6d}"
PORT="${PORT:-8080}"
HEALTH_TIMEOUT="${HEALTH_TIMEOUT:-120}"

DB_NAME=yichen-pay-smoke-db
APP_NAME=yichen-pay-smoke-app
NET_NAME=yichen-pay-smoke-net
LABEL=io.yichen.project=yichen-pay

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK_DIR="$(mktemp -d)"

require() {
  command -v "$1" >/dev/null 2>&1 || {
    echo "缺少依赖：$1" >&2
    exit 2
  }
}
require docker
require curl
require jq

cleanup() {
  rc=$?
  if [ "$rc" -ne 0 ]; then
    echo
    # 变量后面紧跟中文全角括号时必须写 ${VAR}：`$APP_NAME）` 会让 bash 把多字节字符
    # 的前半截当成变量名，在 `set -u` 下直接报 unbound variable，清理就此中断
    echo "---- app 容器最后 200 行日志（${APP_NAME}）----"
    docker logs --tail 200 "$APP_NAME" 2>&1 || true
    echo "---- 容器日志以上 ----"
  fi
  docker rm -f "$APP_NAME" >/dev/null 2>&1 || true
  docker rm -f "$DB_NAME" >/dev/null 2>&1 || true
  docker network rm "$NET_NAME" >/dev/null 2>&1 || true
  rm -rf "$WORK_DIR"
  exit "$rc"
}
trap cleanup EXIT

echo "镜像冒烟 → ${APP_IMAGE}（端口 ${PORT}，健康检查上限 ${HEALTH_TIMEOUT}s）"

# 上一轮被 kill 时留下的同名残留：只按精确名清，不动其他项目的容器
docker rm -f "$APP_NAME" >/dev/null 2>&1 || true
docker rm -f "$DB_NAME" >/dev/null 2>&1 || true
docker network rm "$NET_NAME" >/dev/null 2>&1 || true

docker network create --label "$LABEL" "$NET_NAME" >/dev/null

docker run -d --name "$DB_NAME" --network "$NET_NAME" --label "$LABEL" \
  -e POSTGRES_DB=yichen -e POSTGRES_USER=yichen -e POSTGRES_PASSWORD=yichen \
  "$PG_IMAGE" -c max_connections=200 >/dev/null

for i in $(seq 1 60); do
  if docker exec "$DB_NAME" pg_isready -U yichen -d yichen >/dev/null 2>&1; then
    break
  fi
  if [ "$i" -eq 60 ]; then
    echo "[FAIL] PostgreSQL 60 秒内没有就绪" >&2
    exit 1
  fi
  sleep 1
done
echo "PostgreSQL 就绪"

docker run -d --name "$APP_NAME" --network "$NET_NAME" --label "$LABEL" \
  -p "127.0.0.1:${PORT}:8080" \
  -e DB_URL="jdbc:postgresql://${DB_NAME}:5432/yichen" \
  -e DB_USER=yichen -e DB_PASSWORD=yichen \
  -e YICHEN_GATEWAYS=fake -e YICHEN_GATEWAY=fake \
  -e YICHEN_DEV_ENDPOINTS_ENABLED=true \
  -e YICHEN_WEBHOOK_ENABLED=false \
  "$APP_IMAGE" >/dev/null

BASE_URL="http://127.0.0.1:${PORT}"
HEALTHY=0
started=$SECONDS
while [ $((SECONDS - started)) -lt "$HEALTH_TIMEOUT" ]; do
  if [ "$(docker inspect -f '{{.State.Running}}' "$APP_NAME" 2>/dev/null || echo false)" != "true" ]; then
    echo "[FAIL] app 容器起来后立刻退出（镜像能构建，但不能运行）" >&2
    exit 1
  fi
  code="$(curl -s -o "$WORK_DIR/health.json" -w '%{http_code}' "$BASE_URL/actuator/health" 2>/dev/null || true)"
  if [ "$code" = "200" ] && jq -e '.status == "UP"' "$WORK_DIR/health.json" >/dev/null 2>&1; then
    HEALTHY=1
    break
  fi
  sleep 2
done

if [ "$HEALTHY" -ne 1 ]; then
  echo "[FAIL] ${HEALTH_TIMEOUT}s 内 /actuator/health 没有返回 UP" >&2
  exit 1
fi
echo "[OK] /actuator/health UP（$((SECONDS - started))s）"

# e2e 的退出码原样透传：不允许在这里吞掉任何一项失败
BASE_URL="$BASE_URL" bash "$ROOT/scripts/e2e.sh"
e2e_rc=$?
if [ "$e2e_rc" -ne 0 ]; then
  echo "[FAIL] e2e 未通过（退出码 ${e2e_rc}）" >&2
  exit "$e2e_rc"
fi
echo "[OK] 镜像冒烟通过：${APP_IMAGE} 起了 PostgreSQL + 应用容器，e2e 全绿"
