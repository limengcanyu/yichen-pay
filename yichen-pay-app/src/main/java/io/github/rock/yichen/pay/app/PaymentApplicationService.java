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

    /**
     * 用订阅已保存的支付方式直接扣款（免密），返回支付单号。
     * <p>
     * 渠道拒付时支付单落 {@code FAILED} 并照常返回单号，由调用方按重试策略决定是否再扣；
     * 账单已有在途单时直接返回该单号，不重复扣款。
     *
     * @throws io.github.rock.yichen.pay.core.port.ChannelException 渠道故障或结果未知
     */
    String chargeInvoice(ChargeCommand command);

    /** 发起退款，返回退款单号。 */
    String refund(RefundCommand command);

    /** 处理渠道异步通知，重复通知需幂等。 */
    void handleNotification(String provider, String rawBody, Map<String, String> headers);

    /** 查询支付单详情（不限制商户，供内部与后台使用）。 */
    PaymentDetail queryPayment(String paymentOrderId);

    /** 按商户查询支付单详情，跨商户按不存在处理。 */
    PaymentDetail queryPayment(String merchantId, String paymentOrderId);

    /**
     * 免密扣款命令。{@code merchantOrderNo} 取账单号，{@code idempotencyKey} 由调用方按
     * 账单与尝试序号拼装（如 {@code PAY-<账单号>-A2}），保证同一尝试重放不重复扣款。
     */
    record ChargeCommand(
            String merchantOrderNo,
            String invoiceId,
            String provider,
            String token,
            Money amount,
            String idempotencyKey) {}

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
