package io.github.rock.yichen.pay.app;

import io.github.rock.yichen.pay.core.money.Money;

import java.time.Instant;
import java.util.Map;

/**
 * 支付用例入口。M1 提供实现。
 */
public interface PaymentApplicationService {

    /** 创建支付单，返回支付单号。幂等键冲突时返回已存在的支付单号。 */
    String createPayment(CreatePaymentCommand command);

    /** 发起退款，返回退款单号。 */
    String refund(RefundCommand command);

    /** 处理渠道异步通知，重复通知需幂等。 */
    void handleNotification(String provider, String rawBody, Map<String, String> headers);

    /** 查询支付单详情。 */
    PaymentDetail queryPayment(String paymentOrderId);

    record CreatePaymentCommand(String merchantOrderNo, Money amount, String subject, String idempotencyKey) {
    }

    record RefundCommand(String paymentOrderId, Money amount, String idempotencyKey, String reason) {
    }

    record PaymentDetail(String id, String merchantOrderNo, long amountMinor, String currency,
                         String status, String provider, String channelTradeNo, long refundedMinor,
                         Instant createdAt, Instant updatedAt) {
    }
}
