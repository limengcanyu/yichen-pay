package io.github.rock.yichen.pay.app.gateway;

import io.github.rock.yichen.pay.core.port.PaymentGateway;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本地开发与演示用的假渠道，不参与真实资金流转。
 * <p>
 * 通知格式：{@code orderNo=PO-xxx&status=SUCCEEDED}
 */
public class FakePaymentGateway implements PaymentGateway {

    private final Map<String, ChannelOrder> orders = new ConcurrentHashMap<>();

    @Override
    public String provider() {
        return "fake";
    }

    @Override
    public ChannelOrder create(CreateRequest request) {
        ChannelOrder order = new ChannelOrder(
                request.orderNo(),
                "fake-" + request.orderNo(),
                "PENDING",
                "{}");
        orders.put(request.orderNo(), order);
        return order;
    }

    @Override
    public ChannelOrder query(String channelTradeNo) {
        return orders.values().stream()
                .filter(order -> order.channelTradeNo().equals(channelTradeNo))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知渠道交易号: " + channelTradeNo));
    }

    @Override
    public ChannelRefund refund(RefundRequest request) {
        return new ChannelRefund(
                request.refundNo(),
                "fake-re-" + request.refundNo(),
                "SUCCEEDED",
                "{}");
    }

    @Override
    public void close(String channelTradeNo) {
        // 假渠道无需关单
    }

    @Override
    public ChannelNotification verifyAndParseNotification(String rawBody, Map<String, String> headers) {
        Map<String, String> params = parse(rawBody);
        String orderNo = params.getOrDefault("orderNo", "");
        boolean succeeded = "SUCCEEDED".equals(params.get("status"));
        if (orderNo.isBlank()) {
            throw new IllegalArgumentException("通知缺少 orderNo");
        }
        ChannelOrder order = orders.get(orderNo);
        if (succeeded && order != null) {
            orders.put(orderNo, new ChannelOrder(order.orderNo(), order.channelTradeNo(), "SUCCEEDED", "{}"));
        }
        return new ChannelNotification(
                orderNo,
                order == null ? null : order.channelTradeNo(),
                succeeded,
                rawBody);
    }

    /** 演示用：把渠道订单置为已支付，再由调用方触发回调。 */
    public void markPaid(String orderNo) {
        ChannelOrder order = orders.get(orderNo);
        if (order == null) {
            throw new IllegalArgumentException("渠道订单不存在: " + orderNo);
        }
        orders.put(orderNo, new ChannelOrder(order.orderNo(), order.channelTradeNo(), "SUCCEEDED", "{}"));
    }

    private Map<String, String> parse(String rawBody) {
        Map<String, String> result = new ConcurrentHashMap<>();
        for (String pair : rawBody.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2) {
                result.put(kv[0], kv[1]);
            }
        }
        return result;
    }
}
