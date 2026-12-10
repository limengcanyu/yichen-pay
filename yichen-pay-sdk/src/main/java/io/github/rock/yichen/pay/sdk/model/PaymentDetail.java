package io.github.rock.yichen.pay.sdk.model;

import java.time.Instant;

/**
 * 支付单详情。
 */
public record PaymentDetail(
        String id,
        String merchantOrderNo,
        long amountMinor,
        String currency,
        String status,
        String provider,
        String channelTradeNo,
        long refundedMinor,
        Instant createdAt,
        Instant updatedAt) {}
