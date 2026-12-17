package io.github.rock.yichen.pay.app;

import io.github.rock.yichen.pay.app.metrics.PayMetrics;
import io.github.rock.yichen.pay.app.refund.RefundProperties;
import io.github.rock.yichen.pay.core.billing.Invoice;
import io.github.rock.yichen.pay.core.billing.InvoiceStatus;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.payment.PaymentOrder;
import io.github.rock.yichen.pay.core.payment.PaymentStatus;
import io.github.rock.yichen.pay.core.payment.RefundOrder;
import io.github.rock.yichen.pay.core.payment.RefundStatus;
import io.github.rock.yichen.pay.core.port.ChannelException;
import io.github.rock.yichen.pay.core.port.InvoiceRepository;
import io.github.rock.yichen.pay.core.port.LedgerPort;
import io.github.rock.yichen.pay.core.port.OutboxPort;
import io.github.rock.yichen.pay.core.port.PaymentGateway;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
import io.github.rock.yichen.pay.core.port.RefundOrderRepository;
import io.github.rock.yichen.pay.core.routing.GatewayRegistry;
import io.github.rock.yichen.pay.ledger.PaymentPosting;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PaymentApplicationServiceImpl implements PaymentApplicationService {

    private static final Logger log = LoggerFactory.getLogger(PaymentApplicationServiceImpl.class);
    /** 并发回调冲突的最大重试次数；超过后向上抛出，暴露异常并发。 */
    private static final int MAX_NOTIFICATION_ATTEMPTS = 3;

    private final PaymentOrderRepository paymentOrders;
    private final RefundOrderRepository refundOrders;
    private final InvoiceRepository invoices;
    private final GatewayRegistry gateways;
    private final LedgerPort ledger;
    private final OutboxPort outbox;
    private final Clock clock;
    private final RefundProperties refundProperties;
    private final PayMetrics metrics;
    private final TransactionTemplate transactions;
    /** 未携带商户密钥时支付单归属的默认商户。 */
    private final String defaultMerchantId;

    public PaymentApplicationServiceImpl(
            PaymentOrderRepository paymentOrders,
            RefundOrderRepository refundOrders,
            InvoiceRepository invoices,
            GatewayRegistry gateways,
            LedgerPort ledger,
            OutboxPort outbox,
            Clock clock,
            RefundProperties refundProperties,
            PayMetrics metrics,
            PlatformTransactionManager transactionManager,
            @Value("${yichen.console.default-merchant-id:MRC-DEFAULT}") String defaultMerchantId) {
        this.paymentOrders = paymentOrders;
        this.refundOrders = refundOrders;
        this.invoices = invoices;
        this.gateways = gateways;
        this.ledger = ledger;
        this.outbox = outbox;
        this.clock = clock;
        this.refundProperties = refundProperties;
        this.metrics = metrics;
        this.transactions = new TransactionTemplate(transactionManager);
        this.defaultMerchantId = defaultMerchantId;
    }

    /**
     * 创建支付单：先落库预占幂等键，再调用渠道，最后回写提交结果。
     *
     * <p>预占成功才允许调用渠道，并发请求由唯一索引去重；渠道未受理时删除预占单，
     * 保证失败不占用幂等键，调用方可以用同一键重试。</p>
     */
    @Override
    public String createPayment(CreatePaymentCommand command, String invoiceId) {
        String merchantId = resolveMerchantId(command.merchantId());
        Optional<PaymentOrder> existing = paymentOrders.findByMerchantOrderNoAndIdempotencyKey(
                merchantId, command.merchantOrderNo(), command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get().id();
        }

        String orderNo = newId("PO");
        PaymentOrder reservation = PaymentOrder.create(
                orderNo, command.merchantOrderNo(), command.idempotencyKey(), command.amount(), clock.instant());
        boolean reserved = Boolean.TRUE.equals(
                transactions.execute(status -> paymentOrders.insert(reservation, merchantId, invoiceId)));
        if (!reserved) {
            // 并发下幂等键冲突：以库中已存在的单为准，不再调用渠道
            return paymentOrders
                    .findByMerchantOrderNoAndIdempotencyKey(
                            merchantId, command.merchantOrderNo(), command.idempotencyKey())
                    .map(PaymentOrder::id)
                    .orElseThrow(() -> new IllegalStateException("幂等冲突后未找到支付单"));
        }

        return submitReservedPayment(reservation, command);
    }

    private String submitReservedPayment(PaymentOrder reservation, CreatePaymentCommand command) {
        PaymentGateway.ChannelOrder channelOrder;
        try {
            channelOrder = createOnChannel(command, reservation.id(), reservation);
        } catch (ChannelException ex) {
            // 渠道未受理：释放预占，保持“失败不占用幂等键”的语义
            transactions.executeWithoutResult(status -> paymentOrders.deleteCreated(reservation.id()));
            throw ex;
        }
        markSubmitted(reservation.id(), reservation.provider(), channelOrder.channelTradeNo());
        metrics.paymentCreated();
        return reservation.id();
    }

    /** 回写渠道受理结果；回调已先推进状态时视为已提交，不覆盖。 */
    private void markSubmitted(String orderNo, String provider, String channelTradeNo) {
        try {
            transactions.executeWithoutResult(status -> {
                PaymentOrder current = requirePaymentOrder(orderNo);
                if (current.status() != PaymentStatus.CREATED) {
                    return;
                }
                current.bindProvider(provider);
                current.markSubmitted(channelTradeNo, clock.instant());
                paymentOrders.update(current);
            });
        } catch (OptimisticLockConflictException ex) {
            PaymentStatus latest = requirePaymentOrder(orderNo).status();
            if (latest == PaymentStatus.CREATED) {
                throw ex;
            }
            log.info("提交支付单时状态已被回调推进，按已提交处理: orderNo={}, status={}", orderNo, latest);
        }
    }

    /**
     * 按路由顺序尝试下单。只有渠道未受理（未返回交易号）时才换下一个渠道，
     * 一旦渠道受理就立即返回，避免重复下单；create 阶段不捕获资金，降级不会重复扣款。
     */
    private PaymentGateway.ChannelOrder createOnChannel(
            CreatePaymentCommand command, String orderNo, PaymentOrder order) {
        List<String> failures = new ArrayList<>();
        for (PaymentGateway gateway : gateways.routingOrder()) {
            try {
                PaymentGateway.ChannelOrder channelOrder = gateway.create(
                        new PaymentGateway.CreateRequest(orderNo, command.amount(), command.subject(), null, null));
                order.bindProvider(gateway.provider());
                return channelOrder;
            } catch (ChannelException ex) {
                failures.add(gateway.provider() + ": " + ex.getMessage());
                metrics.channelError(gateway.provider(), ex.retryable());
                if (!ex.retryable()) {
                    throw ex;
                }
                log.warn(
                        "渠道下单失败，准备降级: orderNo={}, provider={}, reason={}",
                        orderNo,
                        gateway.provider(),
                        ex.getMessage());
            }
        }
        throw new ChannelException("所有渠道下单失败: " + String.join("; ", failures), true);
    }

    @Override
    public String refund(RefundCommand command) {
        requirePaymentOwnership(command.merchantId(), command.paymentOrderId());
        Optional<RefundOrder> existing =
                refundOrders.findByPaymentOrderIdAndIdempotencyKey(command.paymentOrderId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get().id();
        }

        // 阶段一：本地落库为 REFUNDING / PROCESSING 并提交，行锁在调用渠道前释放
        RefundTicket ticket = transactions.execute(status -> beginRefund(command));
        return executeRefund(ticket);
    }

    private RefundTicket beginRefund(RefundCommand command) {
        PaymentOrder order = requirePaymentOrder(command.paymentOrderId());
        Money remaining = order.amount().minus(order.refundedAmount());
        if (remaining.isLessThan(command.amount())) {
            throw new IllegalArgumentException("退款金额超过可退余额: " + remaining.minorUnits());
        }

        Instant now = clock.instant();
        String refundNo = newId("RF");

        // 乐观锁保证并发退款只有一个能继续，失败方在阶段一即失败，不会调用渠道
        order.startRefund(now);
        paymentOrders.update(order);

        RefundOrder refund = RefundOrder.create(refundNo, order.id(), command.idempotencyKey(), command.amount(), now);
        refund.markProcessing(now);
        if (!refundOrders.insert(refund)) {
            throw new IllegalStateException("退款幂等冲突: " + refundNo);
        }
        return new RefundTicket(refundNo, order.id(), order.provider(), command.amount(), command.reason());
    }

    /**
     * 阶段外调用渠道，再进入阶段二提交结果。可重试异常表示渠道结果未知，
     * 保留 PROCESSING 交给补偿任务以同一退款单号幂等重放。
     */
    private String executeRefund(RefundTicket ticket) {
        PaymentGateway gateway = gateways.require(ticket.provider());
        PaymentGateway.ChannelRefund channelRefund;
        try {
            channelRefund = gateway.refund(new PaymentGateway.RefundRequest(
                    ticket.paymentOrderId(), ticket.refundNo(), ticket.amount(), ticket.reason()));
        } catch (ChannelException ex) {
            metrics.channelError(ticket.provider(), ex.retryable());
            if (ex.retryable()) {
                log.warn(
                        "渠道退款结果未知，保留待补偿: refundNo={}, provider={}, reason={}",
                        ticket.refundNo(),
                        ticket.provider(),
                        ex.getMessage());
                return ticket.refundNo();
            }
            completeRefund(ticket, false, null, "渠道拒绝退款: " + ex.getMessage());
            throw ex;
        }

        boolean succeeded = "SUCCEEDED".equals(channelRefund.status());
        completeRefund(
                ticket,
                succeeded,
                channelRefund.channelRefundNo(),
                succeeded ? null : "渠道退款失败: " + channelRefund.status());
        return ticket.refundNo();
    }

    /** 阶段二：写退款结果、账本与 Outbox。已终态的退款单直接返回，保证幂等。 */
    private void completeRefund(RefundTicket ticket, boolean succeeded, String channelRefundNo, String failureReason) {
        transactions.executeWithoutResult(
                status -> doCompleteRefund(ticket, succeeded, channelRefundNo, failureReason));
    }

    private void doCompleteRefund(
            RefundTicket ticket, boolean succeeded, String channelRefundNo, String failureReason) {
        RefundOrder refund = refundOrders
                .findById(ticket.refundNo())
                .orElseThrow(() -> new IllegalStateException("退款单不存在: " + ticket.refundNo()));
        if (refund.status() != RefundStatus.PROCESSING) {
            return;
        }

        PaymentOrder payment = requirePaymentOrder(ticket.paymentOrderId());
        Instant now = clock.instant();
        if (succeeded) {
            refund.markSucceeded(channelRefundNo, now);
            payment.applyRefund(refund.amount(), now);
            ledger.post(PaymentPosting.refundSucceeded(refund.id(), refund.amount(), now));
            outbox.append(refundEvent(refund, payment, "refund.succeeded", now));
            metrics.refundSucceeded();
        } else {
            refund.markFailed(failureReason == null ? "渠道退款失败" : failureReason, now);
            payment.cancelRefund(now);
            outbox.append(refundEvent(refund, payment, "refund.failed", now));
            metrics.refundFailed();
        }
        refundOrders.update(refund);
        paymentOrders.update(payment);
    }

    /**
     * 扫描长时间停留在 PROCESSING 的退款单并重放渠道。返回本轮收敛的数量。
     * 供后台调度器调用；渠道必须按退款单号幂等，重复调用不会重复退款。
     */
    public int recoverStaleRefunds() {
        Instant before = clock.instant().minusSeconds(Math.max(refundProperties.getProcessingTimeoutSeconds(), 0));
        List<RefundOrder> stale =
                refundOrders.findStaleProcessing(before, Math.max(refundProperties.getRecoveryBatchSize(), 1));

        int recovered = 0;
        for (RefundOrder refund : stale) {
            RefundTicket ticket = new RefundTicket(refund.id(), refund.paymentOrderId(), null, refund.amount(), null);
            try {
                PaymentOrder payment = requirePaymentOrder(refund.paymentOrderId());
                PaymentGateway gateway = gateways.require(payment.provider());
                PaymentGateway.ChannelRefund result = gateway.refund(
                        new PaymentGateway.RefundRequest(payment.id(), refund.id(), refund.amount(), null));
                boolean succeeded = "SUCCEEDED".equals(result.status());
                completeRefund(
                        ticket, succeeded, result.channelRefundNo(), succeeded ? null : "渠道退款失败: " + result.status());
                recovered++;
            } catch (ChannelException ex) {
                if (!ex.retryable()) {
                    completeRefund(ticket, false, null, "渠道拒绝退款: " + ex.getMessage());
                }
                log.warn(
                        "退款补偿未完成，留待下次重试: refundNo={}, retryable={}, reason={}",
                        refund.id(),
                        ex.retryable(),
                        ex.getMessage());
            } catch (RuntimeException ex) {
                log.warn("退款补偿异常，留待下次重试: refundNo={}, reason={}", refund.id(), ex.getMessage());
            }
        }
        return recovered;
    }

    @Override
    public void handleNotification(String provider, String rawBody, Map<String, String> headers) {
        PaymentGateway gateway = gateways.require(provider);
        PaymentGateway.ChannelNotification notification = gateway.verifyAndParseNotification(rawBody, headers);
        String orderNo = notification.orderNo();

        for (int attempt = 1; ; attempt++) {
            try {
                transactions.executeWithoutResult(status -> applyNotification(provider, notification));
                return;
            } catch (OptimisticLockConflictException ex) {
                PaymentStatus latest = requirePaymentOrder(orderNo).status();
                // 另一并发通知已把单推进到终态，按幂等成功处理，避免渠道因 409 继续重试
                if (latest != PaymentStatus.CREATED && latest != PaymentStatus.PAYING) {
                    return;
                }
                if (attempt >= MAX_NOTIFICATION_ATTEMPTS) {
                    throw ex;
                }
                log.info("渠道通知与并发写入冲突，重试应用: orderNo={}, status={}, attempt={}", orderNo, latest, attempt);
            }
        }
    }

    /**
     * 在事务内应用通知。创建方尚未提交时允许从 {@code CREATED} 直接推进，
     * 覆盖「渠道已受理但本地事务二还没提交」的窗口。
     */
    private void applyNotification(String provider, PaymentGateway.ChannelNotification notification) {
        PaymentOrder order = requirePaymentOrder(notification.orderNo());
        Instant now = clock.instant();

        if (order.status() == PaymentStatus.CREATED) {
            order.bindProvider(provider);
            if (notification.succeeded()) {
                String tradeNo = notification.channelTradeNo();
                if (tradeNo == null || tradeNo.isBlank()) {
                    order.markPaying(now);
                } else {
                    order.markSubmitted(tradeNo, now);
                }
            } else {
                order.markFailed("渠道通知支付失败", now);
                outbox.append(paymentEvent(order, "payment.failed", now));
                paymentOrders.update(order);
                metrics.paymentFailed();
                return;
            }
        }

        // 重复通知幂等：只有支付中的单才允许推进状态
        if (order.status() != PaymentStatus.PAYING) {
            return;
        }

        if (notification.succeeded()) {
            String tradeNo =
                    notification.channelTradeNo() != null ? notification.channelTradeNo() : order.channelTradeNo();
            order.markSucceeded(tradeNo, now);
            ledger.post(PaymentPosting.paymentSucceeded(order.id(), order.amount(), now));
            outbox.append(paymentEvent(order, "payment.succeeded", now));
            paymentOrders.update(order);
            markInvoicePaid(order.id(), now);
            metrics.paymentSucceeded();
        } else {
            order.markFailed("渠道通知支付失败", now);
            outbox.append(paymentEvent(order, "payment.failed", now));
            paymentOrders.update(order);
            metrics.paymentFailed();
        }
    }

    /**
     * 账单支付成功回写。只有 {@code OPEN} 账单才转 {@code PAID}，重复通知与
     * 已作废账单都跳过，保证回调幂等。
     */
    private void markInvoicePaid(String paymentOrderId, Instant now) {
        Optional<String> invoiceId = paymentOrders.findInvoiceId(paymentOrderId);
        if (invoiceId.isEmpty()) {
            return;
        }
        Invoice invoice = invoices.findById(invoiceId.get())
                .orElseThrow(() -> new IllegalStateException("支付单关联的账单不存在: " + invoiceId.get()));
        if (invoice.status() != InvoiceStatus.OPEN) {
            log.info("账单非待支付状态，跳过回写: invoiceId={}, status={}", invoice.id(), invoice.status());
            return;
        }
        invoice.markPaid(paymentOrderId, now);
        invoices.update(invoice);
    }

    @Override
    public PaymentDetail queryPayment(String paymentOrderId) {
        return toDetail(requirePaymentOrder(paymentOrderId));
    }

    @Override
    public PaymentDetail queryPayment(String merchantId, String paymentOrderId) {
        requirePaymentOwnership(merchantId, paymentOrderId);
        return toDetail(requirePaymentOrder(paymentOrderId));
    }

    private PaymentDetail toDetail(PaymentOrder order) {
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
        // 以支付单归属商户作为投递路由键；查不到时为空，由投递器回退全局配置
        String merchantId = paymentOrders.findMerchantId(order.id()).orElse(null);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", eventId);
        payload.put("eventType", eventType);
        payload.put("merchantId", merchantId);
        payload.put("paymentOrderId", order.id());
        payload.put("merchantOrderNo", order.merchantOrderNo());
        payload.put("provider", order.provider());
        payload.put("amountMinor", order.amount().minorUnits());
        payload.put("currency", order.amount().currency().getCurrencyCode());
        payload.put("status", order.status().name());
        payload.put("channelTradeNo", order.channelTradeNo());
        payload.put("occurredAt", now.toString());
        return new OutboxPort.OutboxMessage(eventId, "PAYMENT", order.id(), eventType, merchantId, payload, now);
    }

    private OutboxPort.OutboxMessage refundEvent(
            RefundOrder refund, PaymentOrder payment, String eventType, Instant now) {
        String eventId = newId("EV");
        // 退款事件沿用原支付单的商户归属
        String merchantId = paymentOrders.findMerchantId(payment.id()).orElse(null);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", eventId);
        payload.put("eventType", eventType);
        payload.put("merchantId", merchantId);
        payload.put("refundOrderId", refund.id());
        payload.put("paymentOrderId", payment.id());
        payload.put("merchantOrderNo", payment.merchantOrderNo());
        payload.put("provider", payment.provider());
        payload.put("amountMinor", refund.amount().minorUnits());
        payload.put("currency", refund.amount().currency().getCurrencyCode());
        payload.put("status", refund.status().name());
        payload.put("channelRefundNo", refund.channelRefundNo());
        payload.put("occurredAt", now.toString());
        return new OutboxPort.OutboxMessage(eventId, "REFUND", refund.id(), eventType, merchantId, payload, now);
    }

    private PaymentOrder requirePaymentOrder(String id) {
        return paymentOrders.findById(id).orElseThrow(() -> new NoSuchElementException("支付单不存在: " + id));
    }

    /** merchantId 为空表示未开启多商户（开放模式），不做归属限制。 */
    private void requirePaymentOwnership(String merchantId, String paymentOrderId) {
        if (merchantId == null || merchantId.isBlank()) {
            return;
        }
        String owner = paymentOrders
                .findMerchantId(paymentOrderId)
                .orElseThrow(() -> new NoSuchElementException("支付单不存在: " + paymentOrderId));
        if (!merchantId.equals(owner)) {
            throw new NoSuchElementException("支付单不存在: " + paymentOrderId);
        }
    }

    private String resolveMerchantId(String merchantId) {
        return merchantId == null || merchantId.isBlank() ? defaultMerchantId : merchantId;
    }

    private String newId(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().replace("-", "");
    }

    /** 两阶段退款在事务之间传递的上下文，不包含可变聚合。 */
    private record RefundTicket(String refundNo, String paymentOrderId, String provider, Money amount, String reason) {}
}
