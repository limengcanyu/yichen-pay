package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.money.Money;
import java.util.Map;
import java.util.Optional;

/**
 * 渠道适配端口。每家支付渠道实现该接口，业务层不感知渠道差异。
 */
public interface PaymentGateway {

    /** 渠道唯一标识，如 stripe。 */
    String provider();

    /** 在渠道侧下单，返回渠道交易号。 */
    ChannelOrder create(CreateRequest request);

    /** 主动查询渠道订单，用于回调丢失时的补偿。 */
    ChannelOrder query(String channelTradeNo);

    /** 发起退款。 */
    ChannelRefund refund(RefundRequest request);

    /** 关闭未支付的渠道订单。 */
    void close(String channelTradeNo);

    /**
     * 渠道是否支持免密扣款。默认不支持，供调用方在创建扣款单之前判断，
     * 避免为了一个做不到的渠道先落一条支付单。
     */
    default boolean supportsCharge() {
        return false;
    }

    /**
     * 用已保存的渠道 token 直接扣款（off-session），不经收银台与客户操作。
     * <p>
     * 默认抛异常：只有真正支持自动扣款的渠道才覆盖该方法，业务层按渠道能力降级，
     * 不会因为某个渠道不支持而编译失败。
     *
     * @throws UnsupportedOperationException 渠道不支持自动扣款
     */
    default ChannelCharge charge(ChargeRequest request) {
        throw new UnsupportedOperationException("渠道不支持自动扣款: " + provider());
    }

    /**
     * 只读回查某张扣款单在渠道侧的当前结果，按渠道自己记录的关联字段（如 Stripe 的
     * {@code metadata.orderNo}）反查，不做金额匹配（ADR 0036）。
     * <p>
     * 不发起扣款、不需要幂等键、不改变渠道状态，调用任意次都安全。默认返回空，表示
     * 渠道不支持回查，调用方应保持「结果未知」而不是判失败。
     */
    default Optional<ChannelCharge> queryCharge(String orderNo) {
        return Optional.empty();
    }

    /** 验签并解析渠道异步通知，验签失败必须抛异常。 */
    ChannelNotification verifyAndParseNotification(String rawBody, Map<String, String> headers);

    record CreateRequest(String orderNo, Money amount, String subject, String notifyUrl, String returnUrl) {}

    record ChannelOrder(String orderNo, String channelTradeNo, String status, String rawResponse) {}

    record RefundRequest(String paymentOrderNo, String refundNo, Money amount, String reason) {}

    record ChannelRefund(String refundNo, String channelRefundNo, String status, String rawResponse) {}

    record ChannelNotification(String orderNo, String channelTradeNo, boolean succeeded, String rawBody) {}

    /**
     * 免密扣款请求。
     *
     * @param token          渠道侧返回的支付方式 token，不含卡号
     * @param idempotencyKey 幂等键，重试同一笔扣款时必须复用
     */
    record ChargeRequest(String orderNo, Money amount, String token, String idempotencyKey) {}

    /**
     * 免密扣款结果。渠道拒付（如余额不足）是业务失败，用 {@code succeeded=false}
     * 加 {@code failureCode} 表达，不抛异常；网络或渠道故障才抛 {@code ChannelException}。
     */
    record ChannelCharge(
            String orderNo, String channelTradeNo, boolean succeeded, String failureCode, String rawResponse) {}
}
