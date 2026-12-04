package io.github.rock.yichen.pay.app;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.PaymentOrder;
import io.github.rock.yichen.pay.core.payment.PaymentStatus;
import io.github.rock.yichen.pay.core.payment.RefundOrder;
import io.github.rock.yichen.pay.core.port.ChannelException;
import io.github.rock.yichen.pay.core.port.LedgerPort;
import io.github.rock.yichen.pay.core.port.OutboxPort;
import io.github.rock.yichen.pay.core.port.PaymentGateway;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
import io.github.rock.yichen.pay.core.port.RefundOrderRepository;
import io.github.rock.yichen.pay.core.routing.GatewayRegistry;
import io.github.rock.yichen.pay.ledger.PaymentPosting;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

@Service
public class PaymentApplicationServiceImpl implements PaymentApplicationService {

    private static final Logger log = LoggerFactory.getLogger(PaymentApplicationServiceImpl.class);

    private final PaymentOrderRepository paymentOrders;
    private final RefundOrderRepository refundOrders;
    private final GatewayRegistry gateways;
    private final LedgerPort ledger;
    private final OutboxPort outbox;
    private final Clock clock;

    public PaymentApplicationServiceImpl(PaymentOrderRepository paymentOrders,
                                         RefundOrderRepository refundOrders,
                                         GatewayRegistry gateways,
                                         LedgerPort ledger,
                                         OutboxPort outbox,
                                         Clock clock) {
        this.paymentOrders = paymentOrders;
        this.refundOrders = refundOrders;
        this.gateways = gateways;
        this.ledger = ledger;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Override
    @Transactional
    public String createPayment(CreatePaymentCommand command) {
        return paymentOrders
                .findByMerchantOrderNoAndIdempotencyKey(command.merchantOrderNo(), command.idempotencyKey())
                .map(PaymentOrder::id)
                .orElseGet(() -> doCreatePayment(command));
    }

    private String doCreatePayment(CreatePaymentCommand command) {
        Instant now = clock.instant();
        String orderNo = newId("PO");

        PaymentOrder order = PaymentOrder.create(
                orderNo, command.merchantOrderNo(), command.idempotencyKey(), command.amount(), now);

        PaymentGateway.ChannelOrder channelOrder = createOnChannel(command, orderNo, order);
        order.markSubmitted(channelOrder.channelTradeNo(), now);

        if (!paymentOrders.insert(order)) {
            // 并发下幂等键冲突：以库中已存在的单为准
            return paymentOrders
                    .findByMerchantOrderNoAndIdempotencyKey(command.merchantOrderNo(), command.idempotencyKey())
                    .map(PaymentOrder::id)
                    .orElseThrow(() -> new IllegalStateException("幂等冲突后未找到支付单"));
        }
        return orderNo;
    }

    /**
     * 按路由顺序尝试下单。只有渠道未受理（未返回交易号）时才换下一个渠道，
     * 一旦渠道受理就立即返回，避免重复下单；create 阶段不捕获资金，降级不会重复扣款。
     */
    private PaymentGateway.ChannelOrder createOnChannel(CreatePaymentCommand command, String orderNo,
                                                        PaymentOrder order) {
        List<String> failures = new ArrayList<>();
        for (PaymentGateway gateway : gateways.routingOrder()) {
            try {
                PaymentGateway.ChannelOrder channelOrder = gateway.create(new PaymentGateway.CreateRequest(
                        orderNo, command.amount(), command.subject(), null, null));
                order.bindProvider(gateway.provider());
                return channelOrder;
            } catch (ChannelException ex) {
                failures.add(gateway.provider() + ": " + ex.getMessage());
                if (!ex.retryable()) {
                    throw ex;
                }
                log.warn("渠道下单失败，准备降级: orderNo={}, provider={}, reason={}",
                        orderNo, gateway.provider(), ex.getMessage());
            }
        }
        throw new ChannelException("所有渠道下单失败: " + String.join("; ", failures), true);
    }

    @Override
    @Transactional
    public String refund(RefundCommand command) {
        return refundOrders
                .findByPaymentOrderIdAndIdempotencyKey(command.paymentOrderId(), command.idempotencyKey())
                .map(RefundOrder::id)
                .orElseGet(() -> doRefund(command));
    }

    private String doRefund(RefundCommand command) {
        PaymentOrder order = requirePaymentOrder(command.paymentOrderId());
        Money remaining = order.amount().minus(order.refundedAmount());
        if (remaining.isLessThan(command.amount())) {
            throw new IllegalArgumentException("退款金额超过可退余额: " + remaining.minorUnits());
        }

        Instant now = clock.instant();
        String refundNo = newId("RF");

        // 先落库进入 REFUNDING：乐观锁保证并发退款只有一个能继续，失败方不会调用渠道
        order.startRefund(now);
        paymentOrders.update(order);

        // 退款必须回到支付单实际使用的渠道，不能按当前默认渠道重新路由
        PaymentGateway gateway = gateways.require(order.provider());
        PaymentGateway.ChannelRefund channelRefund = gateway.refund(new PaymentGateway.RefundRequest(
                order.id(), refundNo, command.amount(), command.reason()));

        // 同一事务内重新读取，拿到已递增的 version
        PaymentOrder current = requirePaymentOrder(order.id());
        RefundOrder refund = RefundOrder.create(
                refundNo, current.id(), command.idempotencyKey(), command.amount(), now);
        refund.markProcessing(now);

        if ("SUCCEEDED".equals(channelRefund.status())) {
            refund.markSucceeded(channelRefund.channelRefundNo(), now);
            current.applyRefund(command.amount(), now);
            ledger.post(PaymentPosting.refundSucceeded(refundNo, command.amount(), now));
            outbox.append(refundEvent(refund, current, "refund.succeeded", now));
        } else {
            refund.markFailed("渠道退款失败: " + channelRefund.status(), now);
            current.cancelRefund(now);
            outbox.append(refundEvent(refund, current, "refund.failed", now));
        }

        refundOrders.insert(refund);
        paymentOrders.update(current);
        return refundNo;
    }

    @Override
    @Transactional
    public void handleNotification(String provider, String rawBody, Map<String, String> headers) {
        PaymentGateway gateway = gateways.require(provider);
        PaymentGateway.ChannelNotification notification =
                gateway.verifyAndParseNotification(rawBody, headers);

        PaymentOrder order = requirePaymentOrder(notification.orderNo());

        // 重复通知幂等：只有支付中的单才允许推进状态
        if (order.status() != PaymentStatus.PAYING) {
            return;
        }

        Instant now = clock.instant();
        if (notification.succeeded()) {
            String tradeNo = notification.channelTradeNo() != null
                    ? notification.channelTradeNo()
                    : order.channelTradeNo();
            order.markSucceeded(tradeNo, now);
            ledger.post(PaymentPosting.paymentSucceeded(order.id(), order.amount(), now));
            outbox.append(paymentEvent(order, "payment.succeeded", now));
        } else {
            order.markFailed("渠道通知支付失败", now);
            outbox.append(paymentEvent(order, "payment.failed", now));
        }
        paymentOrders.update(order);
    }

    @Override
    public PaymentDetail queryPayment(String paymentOrderId) {
        PaymentOrder order = requirePaymentOrder(paymentOrderId);
        return new PaymentDetail(
                order.id(),
                order.merchantOrderNo(),
                order.amount().minorUnits(),
                order.amount().currency().getCurrencyCode(),
                order.status().name(),
                order.provider(),
                order.channelTradeNo(),
                order.refundedAmount().minorUnits(),
                order.createdAt(),
                order.updatedAt());
    }

    private OutboxPort.OutboxMessage paymentEvent(PaymentOrder order, String eventType, Instant now) {
        String eventId = newId("EV");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", eventId);
        payload.put("eventType", eventType);
        payload.put("paymentOrderId", order.id());
        payload.put("merchantOrderNo", order.merchantOrderNo());
        payload.put("provider", order.provider());
        payload.put("amountMinor", order.amount().minorUnits());
        payload.put("currency", order.amount().currency().getCurrencyCode());
        payload.put("status", order.status().name());
        payload.put("channelTradeNo", order.channelTradeNo());
        payload.put("occurredAt", now.toString());
        return new OutboxPort.OutboxMessage(eventId, "PAYMENT", order.id(), eventType, payload, now);
    }

    private OutboxPort.OutboxMessage refundEvent(RefundOrder refund, PaymentOrder payment,
                                                 String eventType, Instant now) {
        String eventId = newId("EV");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", eventId);
        payload.put("eventType", eventType);
        payload.put("refundOrderId", refund.id());
        payload.put("paymentOrderId", payment.id());
        payload.put("merchantOrderNo", payment.merchantOrderNo());
        payload.put("provider", payment.provider());
        payload.put("amountMinor", refund.amount().minorUnits());
        payload.put("currency", refund.amount().currency().getCurrencyCode());
        payload.put("status", refund.status().name());
        payload.put("channelRefundNo", refund.channelRefundNo());
        payload.put("occurredAt", now.toString());
        return new OutboxPort.OutboxMessage(eventId, "REFUND", refund.id(), eventType, payload, now);
    }

    private PaymentOrder requirePaymentOrder(String id) {
        return paymentOrders.findById(id)
                .orElseThrow(() -> new NoSuchElementException("支付单不存在: " + id));
    }

    private String newId(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().replace("-", "");
    }
}
