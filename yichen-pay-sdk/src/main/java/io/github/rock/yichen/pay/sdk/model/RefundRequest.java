package io.github.rock.yichen.pay.sdk.model;

/**
 * 退款请求。金额为最小货币单位（分）。
 */
public record RefundRequest(long amountMinor, String currency, String idempotencyKey, String reason) {
}
