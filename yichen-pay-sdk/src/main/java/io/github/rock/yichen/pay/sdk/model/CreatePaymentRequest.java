package io.github.rock.yichen.pay.sdk.model;

/**
 * 创建支付单请求。金额为最小货币单位（分）。
 */
public record CreatePaymentRequest(String merchantOrderNo, long amountMinor, String currency,
                                   String subject, String idempotencyKey) {
}
