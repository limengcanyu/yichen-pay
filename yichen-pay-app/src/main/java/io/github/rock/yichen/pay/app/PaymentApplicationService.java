package io.github.rock.yichen.pay.app;

import io.github.rock.yichen.pay.core.money.Money;
import java.time.Instant;
import java.util.Map;

/**
 * 支付用例入口。M1 提供实现。
 */
public interface PaymentApplicationService {

    /** 创建支付单，返回支付单号。幂等键冲突时返回已存在的支付单号。 */
    default String createPayment(CreatePaymentCommand command) {
        return createPayment(command, null);
    }

    /**
     * 创建支付单并关联账单，返回支付单号。
     *
     * @param invoiceId 账单号，普通支付单为空；用于账单侧回写与在途单唯一约束
     */
    String createPayment(CreatePaymentCommand command, String invoiceId);

    /** 发起退款，返回退款单号。 */
    String refund(RefundCommand command);

    /** 处理渠道异步通知，重复通知需幂等。 */
    void handleNotification(String provider, String rawBody, Map<String, String> headers);

    /** 查询支付单详情（不限制商户，供内部与后台使用）。 */
    PaymentDetail queryPayment(String paymentOrderId);

    /** 按商户查询支付单详情，跨商户按不存在处理。 */
    PaymentDetail queryPayment(String merchantId, String paymentOrderId);

    /** merchantId 为空时归入默认商户，兼容未开启多商户的调用方。 */
    record CreatePaymentCommand(
            String merchantId, String merchantOrderNo, Money amount, String subject, String idempotencyKey) {}

    /** merchantId 非空时校验支付单归属，跨商户按不存在处理。 */
    record RefundCommand(
            String merchantId, String paymentOrderId, Money amount, String idempotencyKey, String reason) {}

    record PaymentDetail(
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
}
