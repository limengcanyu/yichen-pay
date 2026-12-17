#!/usr/bin/env bash
# 端到端验收：支付 -> 回调 -> 查询 -> 部分退款 -> 超额退款被拒 -> 全额退款 -> 流水导入 -> 对账 -> 工单处理
# 依赖：curl、jq；目标服务需启用 fake 渠道与 /api/dev 调试端点（docker compose 默认满足）。
set -uo pipefail

BASE_URL="${BASE_URL:-http://localhost:8080}"
API_KEY="${YICHEN_API_KEY:-}"
PROVIDER="${YICHEN_GATEWAY:-fake}"

WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT

PASS=0
FAIL=0
RUN_ID="$(date +%s)-$$"
AMOUNT=1000

ok() {
  PASS=$((PASS + 1))
  printf '  ✅ %s\n' "$1"
}

bad() {
  FAIL=$((FAIL + 1))
  printf '  ❌ %s\n' "$1"
}

require() {
  command -v "$1" >/dev/null 2>&1 || {
    echo "缺少依赖：$1" >&2
    exit 2
  }
}
require curl
require jq

# request METHOD PATH [JSON_BODY]，结果写入 HTTP_CODE / HTTP_BODY
request() {
  local method="$1" path="$2" body="${3:-}"
  local args=(-sS -X "$method" "$BASE_URL$path" -H 'Content-Type: application/json'
    -o "$WORK_DIR/body.json" -w '%{http_code}')
  [[ -n "$API_KEY" ]] && args+=(-H "X-API-Key: $API_KEY")
  [[ -n "$body" ]] && args+=(-d "$body")
  HTTP_CODE="$(curl "${args[@]}")"
  HTTP_BODY="$(cat "$WORK_DIR/body.json")"
}

expect_code() {
  local desc="$1" expected="$2"
  if [[ "$HTTP_CODE" == "$expected" ]]; then
    ok "${desc}（HTTP ${HTTP_CODE}）"
  else
    bad "${desc}（期望 ${expected}，实际 ${HTTP_CODE}：${HTTP_BODY}）"
  fi
}

expect_jq() {
  local desc="$1" expr="$2"
  if jq -e "$expr" >/dev/null 2>&1 <<<"$HTTP_BODY"; then
    ok "$desc"
  else
    bad "${desc}（响应：${HTTP_BODY}）"
  fi
}

echo "端到端验收 → ${BASE_URL}（provider=${PROVIDER}）"

request GET /actuator/health
expect_code "健康检查可用" 200
expect_jq "健康状态为 UP" '.status == "UP"'

MERCHANT_ORDER="E2E-$RUN_ID"
IDEM="e2e-create-$RUN_ID"
request POST /api/payments "$(jq -nc \
  --arg no "$MERCHANT_ORDER" --arg key "$IDEM" --argjson amount "$AMOUNT" \
  '{merchantOrderNo:$no, amountMinor:$amount, currency:"CNY", subject:"e2e", idempotencyKey:$key}')"
expect_code "创建支付单" 201
PAYMENT_ID="$(jq -r '.id // empty' <<<"$HTTP_BODY")"
if [[ -n "$PAYMENT_ID" ]]; then
  ok "支付单号 $PAYMENT_ID"
else
  if [[ "$HTTP_CODE" == "401" ]]; then
    echo "提示：目标库已有生效商户密钥，请换用空的演示库，或传 YICHEN_API_KEY=你的密钥 后重试" >&2
  fi
  bad "响应缺少支付单号"
  exit 1
fi

request POST /api/payments "$(jq -nc \
  --arg no "$MERCHANT_ORDER" --arg key "$IDEM" --argjson amount "$AMOUNT" \
  '{merchantOrderNo:$no, amountMinor:$amount, currency:"CNY", subject:"e2e", idempotencyKey:$key}')"
expect_code "幂等键重复创建" 201
expect_jq "返回同一支付单号" ".id == \"$PAYMENT_ID\""

request POST "/api/dev/payments/$PAYMENT_ID/pay"
expect_code "模拟渠道支付成功" 200

request GET "/api/payments/$PAYMENT_ID"
expect_code "查询支付单" 200
expect_jq "支付状态为 SUCCEEDED 且渠道单号已写入" \
  '.status == "SUCCEEDED" and (.channelTradeNo // "") != ""'
CHANNEL_TRADE_NO="$(jq -r '.channelTradeNo // empty' <<<"$HTTP_BODY")"

request POST "/api/payments/$PAYMENT_ID/refunds" "$(jq -nc \
  --arg key "e2e-refund-a-$RUN_ID" \
  '{amountMinor:300, currency:"CNY", idempotencyKey:$key, reason:"部分退款"}')"
expect_code "部分退款 300 分" 201
REFUND_ID="$(jq -r '.id // empty' <<<"$HTTP_BODY")"

request GET "/api/payments/$PAYMENT_ID"
expect_jq "已退金额 300、状态为 PARTIALLY_REFUNDED" \
  '.refundedMinor == 300 and .status == "PARTIALLY_REFUNDED"'

request POST "/api/payments/$PAYMENT_ID/refunds" "$(jq -nc \
  --arg key "e2e-refund-over-$RUN_ID" \
  '{amountMinor:999999, currency:"CNY", idempotencyKey:$key}')"
expect_code "超额退款被拒绝" 400

request POST "/api/payments/$PAYMENT_ID/refunds" "$(jq -nc \
  --arg key "e2e-refund-a-$RUN_ID" \
  '{amountMinor:300, currency:"CNY", idempotencyKey:$key, reason:"部分退款"}')"
expect_code "退款幂等键重复提交" 201
if [[ -n "$REFUND_ID" ]]; then
  expect_jq "返回同一退款单号" ".id == \"$REFUND_ID\""
fi

request POST "/api/payments/$PAYMENT_ID/refunds" "$(jq -nc \
  --arg key "e2e-refund-b-$RUN_ID" --argjson amount "$((AMOUNT - 300))" \
  '{amountMinor:$amount, currency:"CNY", idempotencyKey:$key, reason:"退剩余"}')"
expect_code "全额退剩余金额" 201

request GET "/api/payments/$PAYMENT_ID"
expect_jq "已退金额等于原额、状态为 REFUNDED" \
  ".refundedMinor == $AMOUNT and .status == \"REFUNDED\""

NOW_ISO="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
BIZ_DATE="$(TZ=Asia/Shanghai date +%F)"
request POST "/api/reconciliation/statements?provider=$PROVIDER" "$(jq -nc \
  --arg bizNo "$CHANNEL_TRADE_NO" --argjson amount "$AMOUNT" --arg at "$NOW_ISO" \
  '[{kind:"PAYMENT", bizNo:$bizNo, amountMinor:$amount, currency:"CNY", status:"SUCCEEDED", occurredAt:$at}]')"
expect_code "导入渠道资金流水" 200
expect_jq "流水已入库或此前已导入" '.imported + .skipped >= 1'

request POST "/api/reconciliation/batches?bizDate=$BIZ_DATE"
expect_code "触发日终对账" 200
BATCH_ID="$(jq -r '.id // empty' <<<"$HTTP_BODY")"

request POST "/api/reconciliation/batches/$BATCH_ID/rerun"
expect_code "重跑对账批次（纳入补录流水）" 200
BATCH_ID="$(jq -r '.id // empty' <<<"$HTTP_BODY")"

request GET "/api/reconciliation/batches/$BATCH_ID"
expect_code "查询对账批次明细" 200
expect_jq "本笔支付与渠道流水匹配" \
  ".items[] | select(.kind == \"PAYMENT\" and .bizNo == \"$CHANNEL_TRADE_NO\") | .diffType == \"MATCHED\""

# 再补一条渠道独有流水，制造真实差异，验证工单生成与关闭
request POST "/api/reconciliation/statements?provider=$PROVIDER" "$(jq -nc \
  --arg bizNo "fake-E2E-CHANNEL-ONLY-$RUN_ID" --arg at "$NOW_ISO" \
  '[{kind:"PAYMENT", bizNo:$bizNo, amountMinor:1, currency:"CNY", status:"SUCCEEDED", occurredAt:$at}]')"
expect_code "导入渠道独有流水" 200
expect_jq "渠道独有流水已入库" '.imported + .skipped >= 1'

request POST "/api/reconciliation/batches/$BATCH_ID/rerun"
expect_code "重跑对账批次（纳入差异流水）" 200
BATCH_ID="$(jq -r '.id // empty' <<<"$HTTP_BODY")"

request GET "/api/reconciliation/batches/$BATCH_ID"
expect_code "查询含差异的对账批次" 200
expect_jq "渠道独有流水被标记为 CHANNEL_ONLY" \
  ".items[] | select(.kind == \"PAYMENT\" and .bizNo == \"fake-E2E-CHANNEL-ONLY-$RUN_ID\") | .diffType == \"CHANNEL_ONLY\""
expect_jq "差异自动生成 OPEN 工单" '.tickets | length > 0 and .[0].status == "OPEN"'

TICKET_ID="$(jq -r '.tickets[0].id // empty' <<<"$HTTP_BODY")"
request POST "/api/reconciliation/tickets/$TICKET_ID/resolve" '{"remark":"e2e 处理"}'
expect_code "处理差错工单" 200
expect_jq "工单状态为 RESOLVED" '.status == "RESOLVED"'

echo
if [[ "$FAIL" -eq 0 ]]; then
  echo "端到端验收通过：$PASS 项"
  exit 0
fi
echo "端到端验收失败：$PASS 项通过，$FAIL 项失败"
exit 1
