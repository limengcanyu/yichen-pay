package io.github.rock.yichen.pay.app.payment;

/**
 * 关单被业务规则拒绝：单已支付/退款中（应走退款），或渠道侧拒绝取消（可能已确认成功）。
 * <p>
 * 映射为 HTTP 409，调用方应查询支付单当前状态或等渠道通知，不应重试（ADR 0083）。
 */
public class PaymentCloseRejectedException extends RuntimeException {

    public PaymentCloseRejectedException(String message) {
        super(message);
    }
}
