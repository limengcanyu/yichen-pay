package io.github.rock.yichen.pay.app.gateway;

import io.github.rock.yichen.pay.core.port.ChannelStatementPort;
import io.github.rock.yichen.pay.core.port.PaymentGateway;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本地开发与演示用的假渠道，不参与真实资金流转。
 * <p>
 * 通知格式：{@code orderNo=PO-xxx&status=SUCCEEDED}
 */
public class FakePaymentGateway implements PaymentGateway {

    private final FakeChannelStatementProvider statements;
    private final Map<String, ChannelOrder> orders = new ConcurrentHashMap<>();
    private final Map<String, CreateRequest> requests = new ConcurrentHashMap<>();
    private final Map<String, ChannelRefund> refunds = new ConcurrentHashMap<>();

    public FakePaymentGateway(FakeChannelStatementProvider statements) {
        this.statements = statements;
    }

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
        requests.put(request.orderNo(), request);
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
        // 按退款单号幂等，补偿任务重复调用不会产生新的退款流水
        return refunds.computeIfAbsent(request.refundNo(), key -> {
            ChannelRefund refund = new ChannelRefund(
                    request.refundNo(),
                    "fake-re-" + request.refundNo(),
                    "SUCCEEDED",
                    "{}");
            statements.record(new ChannelStatementPort.ChannelStatementRecord(
                    ChannelStatementPort.Kind.REFUND,
                    refund.channelRefundNo(),
                    request.amount().minorUnits(),
                    request.amount().currency().getCurrencyCode(),
                    refund.status(),
                    Instant.now()));
            return refund;
        });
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
        if (succeeded && order != null && !"SUCCEEDED".equals(order.status())) {
            orders.put(orderNo, new ChannelOrder(order.orderNo(), order.channelTradeNo(), "SUCCEEDED", "{}"));
            recordPaymentSuccess(orderNo);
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
        if (!"SUCCEEDED".equals(order.status())) {
            orders.put(orderNo, new ChannelOrder(order.orderNo(), order.channelTradeNo(), "SUCCEEDED", "{}"));
            recordPaymentSuccess(orderNo);
        }
    }

    private void recordPaymentSuccess(String orderNo) {
        ChannelOrder order = orders.get(orderNo);
        CreateRequest request = requests.get(orderNo);
        if (order == null || request == null) {
            return;
        }
        statements.record(new ChannelStatementPort.ChannelStatementRecord(
                ChannelStatementPort.Kind.PAYMENT,
                order.channelTradeNo(),
                request.amount().minorUnits(),
                request.amount().currency().getCurrencyCode(),
                "SUCCEEDED",
                Instant.now()));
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
