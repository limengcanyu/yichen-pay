package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.money.Money;

import java.util.Map;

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

    /** 验签并解析渠道异步通知，验签失败必须抛异常。 */
    ChannelNotification verifyAndParseNotification(String rawBody, Map<String, String> headers);

    record CreateRequest(String orderNo, Money amount, String subject, String notifyUrl, String returnUrl) {
    }

    record ChannelOrder(String orderNo, String channelTradeNo, String status, String rawResponse) {
    }

    record RefundRequest(String paymentOrderNo, String refundNo, Money amount, String reason) {
    }

    record ChannelRefund(String refundNo, String channelRefundNo, String status, String rawResponse) {
    }

    record ChannelNotification(String orderNo, String channelTradeNo, boolean succeeded, String rawBody) {
    }
}
