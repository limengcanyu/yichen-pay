package io.github.rock.yichen.pay.app.gateway;

import io.github.rock.yichen.pay.core.port.ChannelException;
import io.github.rock.yichen.pay.core.port.ChannelStatementPort;
import io.github.rock.yichen.pay.core.port.PaymentGateway;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本地开发与演示用的假渠道，不参与真实资金流转。
 * <p>
 * 通知格式：{@code orderNo=PO-xxx&status=SUCCEEDED}
 */
public class FakePaymentGateway implements PaymentGateway {

    private final FakeChannelStatementProvider statements;
    /** 假渠道侧订单，模拟渠道交易状态。 */
    private final Map<String, ChannelOrder> orders = new ConcurrentHashMap<>();
    /** 创建请求留档，用于回放与调试。 */
    private final Map<String, CreateRequest> requests = new ConcurrentHashMap<>();
    /** 假渠道侧退款，按退款单号索引。 */
    private final Map<String, ChannelRefund> refunds = new ConcurrentHashMap<>();
    /** 已关闭的渠道交易号；关单幂等，重复关闭不产生新状态。 */
    private final java.util.Set<String> closedTradeNos = ConcurrentHashMap.newKeySet();

    public FakePaymentGateway(FakeChannelStatementProvider statements) {
        this.statements = statements;
    }

    @Override
    public String provider() {
        return "fake";
    }

    @Override
    public ChannelOrder create(CreateRequest request) {
        ChannelOrder order = new ChannelOrder(request.orderNo(), "fake-" + request.orderNo(), "PENDING", "{}");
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
            ChannelRefund refund =
                    new ChannelRefund(request.refundNo(), "fake-re-" + request.refundNo(), "SUCCEEDED", "{}");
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

    /**
     * 关闭渠道订单（ADR 0083）。
     * <p>
     * 交易号以 {@code uncancelable-} 开头时抛不可重试异常，模拟「意图已被确认成功、渠道拒绝取消」，
     * 供集成测试覆盖「关单失败不改本地状态」这条路径。其余情况记入已关闭集合，重复关闭幂等。
     */
    @Override
    public void close(String channelTradeNo) {
        if (channelTradeNo.startsWith("uncancelable-")) {
            throw new ChannelException("假渠道拒绝关闭（意图已成功）: " + channelTradeNo, false);
        }
        closedTradeNos.add(channelTradeNo);
    }

    /** 渠道侧是否已关闭某交易号，供测试断言。 */
    public boolean isClosed(String channelTradeNo) {
        return closedTradeNos.contains(channelTradeNo);
    }

    @Override
    public boolean supportsCharge() {
        return true;
    }

    /**
     * 假渠道免密扣款：
     * <ul>
     *   <li>token 以 {@code fail_} 开头一律视为拒付，便于验证重试阶梯</li>
     *   <li>token 以 {@code unknown_} 开头模拟「渠道已扣款但响应超时」：渠道侧记为成功并抛可重试异常，
     *       用同一支付单号重放即返回成功，用于验证结果未知的自动收口</li>
     *   <li>其余 token 直接成功并记入渠道流水，供对账闭环</li>
     * </ul>
     */
    @Override
    public ChannelCharge charge(ChargeRequest request) {
        ChannelOrder existing = orders.get(request.orderNo());
        if (existing != null) {
            // 同一支付单重复扣款按已受理处理，模拟渠道幂等
            return new ChannelCharge(
                    request.orderNo(),
                    existing.channelTradeNo(),
                    "SUCCEEDED".equals(existing.status()),
                    null,
                    existing.rawResponse());
        }
        String tradeNo = "fake-" + request.orderNo();
        if (request.token() != null && request.token().startsWith("fail_")) {
            return new ChannelCharge(request.orderNo(), tradeNo, false, "card_declined", "{}");
        }
        if (request.token() != null && request.token().startsWith("unknown_")) {
            // 渠道侧已完成扣款，但响应超时：调用方看到可重试异常，重放同一支付单号能拿到成功结果
            requests.put(request.orderNo(), new CreateRequest(request.orderNo(), request.amount(), null, null, null));
            orders.put(request.orderNo(), new ChannelOrder(request.orderNo(), tradeNo, "SUCCEEDED", "{}"));
            recordPaymentSuccess(request.orderNo());
            throw new ChannelException("渠道响应超时，扣款结果未知", true);
        }
        requests.put(request.orderNo(), new CreateRequest(request.orderNo(), request.amount(), null, null, null));
        orders.put(request.orderNo(), new ChannelOrder(request.orderNo(), tradeNo, "SUCCEEDED", "{}"));
        recordPaymentSuccess(request.orderNo());
        return new ChannelCharge(request.orderNo(), tradeNo, true, null, "{}");
    }

    /** 假渠道按支付单号回查：订单不存在即表示「渠道侧没有这张单」，调用方应保持未知。 */
    @Override
    public Optional<ChannelCharge> queryCharge(String orderNo) {
        ChannelOrder order = orders.get(orderNo);
        if (order == null) {
            return Optional.empty();
        }
        boolean succeeded = "SUCCEEDED".equals(order.status());
        return Optional.of(new ChannelCharge(
                orderNo, order.channelTradeNo(), succeeded, succeeded ? null : order.status(), order.rawResponse()));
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
        return new ChannelNotification(orderNo, order == null ? null : order.channelTradeNo(), succeeded, rawBody);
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
