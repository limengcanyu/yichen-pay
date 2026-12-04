package io.github.rock.yichen.pay.adapter.stripe;

import io.github.rock.yichen.pay.core.port.PaymentGateway;

import java.util.Map;
import java.util.Objects;

/**
 * Stripe 渠道适配器。M0 仅保留接口骨架，M1 用测试模式实现。
 */
public class StripePaymentGateway implements PaymentGateway {

    private final String secretKey;

    public StripePaymentGateway(String secretKey) {
        this.secretKey = Objects.requireNonNull(secretKey, "secretKey");
    }

    @Override
    public String provider() {
        return "stripe";
    }

    @Override
    public ChannelOrder create(CreateRequest request) {
        throw notImplemented();
    }

    @Override
    public ChannelOrder query(String channelTradeNo) {
        throw notImplemented();
    }

    @Override
    public ChannelRefund refund(RefundRequest request) {
        throw notImplemented();
    }

    @Override
    public void close(String channelTradeNo) {
        throw notImplemented();
    }

    @Override
    public ChannelNotification verifyAndParseNotification(String rawBody, Map<String, String> headers) {
        throw notImplemented();
    }

    private UnsupportedOperationException notImplemented() {
        return new UnsupportedOperationException("M0 骨架：Stripe 适配器将在 M1 实现");
    }
}
