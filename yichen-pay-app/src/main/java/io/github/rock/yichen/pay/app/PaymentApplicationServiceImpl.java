package io.github.rock.yichen.pay.app;

import io.github.rock.yichen.pay.app.lock.LockScope;
import io.github.rock.yichen.pay.app.lock.LockTimeoutException;
import io.github.rock.yichen.pay.app.lock.StatementLockTimeout;
import io.github.rock.yichen.pay.app.metrics.PayMetrics;
import io.github.rock.yichen.pay.app.payment.PaymentCloseRejectedException;
import io.github.rock.yichen.pay.app.refund.RefundProperties;
import io.github.rock.yichen.pay.app.support.ColumnWidths;
import io.github.rock.yichen.pay.core.billing.Invoice;
import io.github.rock.yichen.pay.core.billing.InvoiceStatus;
import io.github.rock.yichen.pay.core.billing.PaymentMethod;
import io.github.rock.yichen.pay.core.billing.Subscription;
import io.github.rock.yichen.pay.core.billing.SubscriptionStatus;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.IllegalStateTransitionException;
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
import io.github.rock.yichen.pay.core.port.PaymentMethodRepository;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
import io.github.rock.yichen.pay.core.port.RefundOrderRepository;
import io.github.rock.yichen.pay.core.port.SubscriptionRepository;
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
import org.springframework.dao.DataAccessException;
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
    private final SubscriptionRepository subscriptions;
    private final PaymentMethodRepository paymentMethods;
    private final GatewayRegistry gateways;
    private final LedgerPort ledger;
    private final OutboxPort outbox;
    private final Clock clock;
    private final RefundProperties refundProperties;
    private final PayMetrics metrics;
    private final TransactionTemplate transactions;
    private final StatementLockTimeout lockTimeouts;
    /** 未携带商户密钥时支付单归属的默认商户。 */
    private final String defaultMerchantId;
    /** 退款单行锁的等待上限（毫秒，ADR 0135）；{@code <=0} 表示不限。 */
    private final long refundLockTimeoutMs;

    public PaymentApplicationServiceImpl(
            PaymentOrderRepository paymentOrders,
            RefundOrderRepository refundOrders,
            InvoiceRepository invoices,
            SubscriptionRepository subscriptions,
            PaymentMethodRepository paymentMethods,
            GatewayRegistry gateways,
            LedgerPort ledger,
            OutboxPort outbox,
            Clock clock,
            RefundProperties refundProperties,
            PayMetrics metrics,
            PlatformTransactionManager transactionManager,
            StatementLockTimeout lockTimeouts,
            @Value("${yichen.console.default-merchant-id:MRC-DEFAULT}") String defaultMerchantId,
            @Value("${yichen.refund.lock-timeout-ms:3000}") long refundLockTimeoutMs) {
        this.paymentOrders = paymentOrders;
        this.refundOrders = refundOrders;
        this.invoices = invoices;
        this.subscriptions = subscriptions;
        this.paymentMethods = paymentMethods;
        this.gateways = gateways;
        this.ledger = ledger;
        this.outbox = outbox;
        this.clock = clock;
        this.refundProperties = refundProperties;
        this.metrics = metrics;
        this.transactions = new TransactionTemplate(transactionManager);
        this.lockTimeouts = lockTimeouts;
        this.defaultMerchantId = defaultMerchantId;
        this.refundLockTimeoutMs = refundLockTimeoutMs;
    }

    /** 账单 → 订阅 → 商户；历史数据缺归属时回落默认商户并留痕。 */
    private String resolveInvoiceMerchantId(String invoiceId) {
        String merchantId = invoices.findById(invoiceId)
                .map(invoice ->
                        subscriptions.findMerchantId(invoice.subscriptionId()).orElse(null))
                .orElse(null);
        if (merchantId == null || merchantId.isBlank()) {
            log.warn("账单缺少订阅商户归属，扣款单回落默认商户: invoiceId={}, merchant={}", invoiceId, defaultMerchantId);
            return defaultMerchantId;
        }
        return merchantId;
    }

    /**
     * 创建支付单：先落库预占幂等键，再调用渠道，最后回写提交结果。
     *
     * <p>预占成功才允许调用渠道，并发请求由唯一索引去重；渠道未受理时删除预占单，
     * 保证失败不占用幂等键，调用方可以用同一键重试。</p>
     */
    @Override
    public String createPayment(CreatePaymentCommand command, String invoiceId) {
        ColumnWidths.requireWithin(ColumnWidths.PAYMENT_ORDER_MERCHANT_ORDER_NO, command.merchantOrderNo());
        ColumnWidths.requireWithin(ColumnWidths.PAYMENT_ORDER_IDEMPOTENCY_KEY, command.idempotencyKey());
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

    /**
     * 免密扣款：先落一条关联账单的支付单预占幂等键，再调渠道扣款，最后在一个事务内回写结果。
     * <p>
     * 账单已有在途单时直接返回该单号，重复调度不会重复扣款；渠道拒付（余额不足等）落
     * {@code FAILED} 并照常返回单号，由调用方按重试阶梯决定下一次尝试；渠道异常时按
     * {@code retryable} 区分——拒付类直接失败，结果未知的单留在 {@code PAYING}，
     * 不自动重扣，交给对账与人工处理（与退款补偿同一思路）。
     */
    @Override
    public String chargeInvoice(ChargeCommand command) {
        Optional<PaymentOrder> active = paymentOrders.findActiveByInvoiceId(command.invoiceId());
        if (active.isPresent()) {
            return active.get().id();
        }

        PaymentGateway gateway = gateways.require(command.provider());
        if (!gateway.supportsCharge()) {
            throw new UnsupportedOperationException("渠道不支持自动扣款: " + command.provider());
        }

        // 扣款单继承订阅的商户归属（ADR 0037），取不到时回落默认商户
        String merchantId = resolveInvoiceMerchantId(command.invoiceId());
        String orderNo = newId("PO");
        PaymentOrder reservation = PaymentOrder.create(
                orderNo, command.merchantOrderNo(), command.idempotencyKey(), command.amount(), clock.instant());
        reservation.bindProvider(command.provider());
        boolean reserved = Boolean.TRUE.equals(transactions.execute(status ->
                paymentOrders.insert(reservation, merchantId, command.invoiceId(), command.paymentMethodId())));
        if (!reserved) {
            // 同一尝试的幂等键已存在（重放）或并发建单：以库中单据为准，不再扣款
            return paymentOrders
                    .findByMerchantOrderNoAndIdempotencyKey(
                            merchantId, command.merchantOrderNo(), command.idempotencyKey())
                    .map(PaymentOrder::id)
                    .or(() -> paymentOrders
                            .findActiveByInvoiceId(command.invoiceId())
                            .map(PaymentOrder::id))
                    .orElseThrow(() -> new IllegalStateException("扣款幂等冲突后未找到支付单: " + command.invoiceId()));
        }

        PaymentGateway.ChannelCharge charge;
        try {
            charge = gateway.charge(new PaymentGateway.ChargeRequest(
                    orderNo, command.amount(), command.token(), command.idempotencyKey()));
        } catch (ChannelException ex) {
            metrics.channelError(command.provider(), ex.retryable());
            if (ex.retryable()) {
                transactions.executeWithoutResult(status -> markChargeUnknown(orderNo));
            } else {
                transactions.executeWithoutResult(status -> failCharge(orderNo, "渠道拒绝扣款: " + ex.getMessage()));
            }
            throw ex;
        }

        transactions.executeWithoutResult(status -> applyChargeResult(command.provider(), charge));
        return orderNo;
    }

    /** 扣款结果回写：成功复用通知链路（账本 + Outbox + 账单回写），失败只记失败原因。 */
    private void applyChargeResult(String provider, PaymentGateway.ChannelCharge charge) {
        if (!charge.succeeded()) {
            String code =
                    charge.failureCode() == null || charge.failureCode().isBlank() ? "未返回失败原因" : charge.failureCode();
            failCharge(charge.orderNo(), "渠道扣款失败: " + code);
            return;
        }
        applyNotification(
                provider,
                new PaymentGateway.ChannelNotification(
                        charge.orderNo(), charge.channelTradeNo(), true, charge.rawResponse()));
    }

    private void failCharge(String orderNo, String reason) {
        PaymentOrder order = requirePaymentOrder(orderNo);
        if (order.status() != PaymentStatus.CREATED && order.status() != PaymentStatus.PAYING) {
            return;
        }
        Instant now = clock.instant();
        order.markFailed(reason, now);
        outbox.append(paymentEvent(order, "payment.failed", now));
        paymentOrders.update(order);
        metrics.paymentFailed();
    }

    /**
     * 渠道结果未知：留在 {@code PAYING} 并由唯一在途单约束挡住后续自动重扣，
     * 由渠道对账暴露真实结果，避免换幂等键重复扣款。
     */
    private void markChargeUnknown(String orderNo) {
        PaymentOrder order = requirePaymentOrder(orderNo);
        if (order.status() != PaymentStatus.CREATED) {
            return;
        }
        order.markPaying(clock.instant());
        paymentOrders.update(order);
    }

    /**
     * 结果未知的扣款单收口：原幂等键 + 原 token 重放一次渠道调用。
     * <p>
     * Stripe 的幂等键重放返回同一 PaymentIntent，fake 按支付单号幂等，二者都不会二次扣款；
     * 拿到确定结果后复用通知回写路径。缺支付方式的历史单不猜测，交人工核对。
     */
    @Override
    public SettlementOutcome settleUnknownCharge(String paymentOrderId) {
        PaymentOrder order = requirePaymentOrder(paymentOrderId);
        if (order.status() != PaymentStatus.PAYING) {
            return SettlementOutcome.SKIPPED;
        }
        Optional<String> methodId = paymentOrders.findPaymentMethodId(paymentOrderId);
        if (methodId.isEmpty()) {
            log.warn("扣款单缺少支付方式，无法重放，改为渠道只读回查: orderNo={}", paymentOrderId);
            return recoverUnknownCharge(paymentOrderId);
        }
        Optional<PaymentMethod> method = paymentMethods.findById(methodId.get());
        if (method.isEmpty()) {
            log.warn("扣款单引用的支付方式不存在，改为渠道只读回查: orderNo={}, paymentMethodId={}", paymentOrderId, methodId.get());
            return recoverUnknownCharge(paymentOrderId);
        }
        PaymentGateway gateway = gateways.require(method.get().provider());
        if (!gateway.supportsCharge()) {
            log.warn(
                    "渠道不支持免密扣款，无法重放，改为渠道只读回查: orderNo={}, provider={}",
                    paymentOrderId,
                    method.get().provider());
            return recoverUnknownCharge(paymentOrderId);
        }

        PaymentGateway.ChannelCharge charge;
        try {
            charge = gateway.charge(new PaymentGateway.ChargeRequest(
                    order.id(), order.amount(), method.get().token(), order.idempotencyKey()));
        } catch (ChannelException ex) {
            metrics.channelError(method.get().provider(), ex.retryable());
            log.info("扣款结果仍未知，保留 PAYING 待下一轮: orderNo={}, retryable={}", paymentOrderId, ex.retryable());
            return ex.retryable() ? SettlementOutcome.STILL_UNKNOWN : SettlementOutcome.UNRESOLVABLE;
        }

        transactions.executeWithoutResult(status -> {
            applyChargeResult(method.get().provider(), charge);
        });
        // 结果回写后重新读取，确认落到的终态
        PaymentStatus settled = requirePaymentOrder(paymentOrderId).status();
        if (settled == PaymentStatus.SUCCEEDED) {
            log.info("扣款结果未知已收口为成功: orderNo={}, tradeNo={}", paymentOrderId, charge.channelTradeNo());
            return SettlementOutcome.SUCCEEDED;
        }
        if (settled == PaymentStatus.FAILED) {
            log.info("扣款结果未知已收口为失败: orderNo={}, reason={}", paymentOrderId, charge.failureCode());
            return SettlementOutcome.FAILED;
        }
        return SettlementOutcome.STILL_UNKNOWN;
    }

    @Override
    public SettlementOutcome recoverUnknownCharge(String paymentOrderId) {
        PaymentOrder order = requirePaymentOrder(paymentOrderId);
        if (order.status() != PaymentStatus.PAYING) {
            return SettlementOutcome.SKIPPED;
        }
        PaymentGateway gateway = gateways.require(order.provider());
        Optional<PaymentGateway.ChannelCharge> found;
        try {
            found = gateway.queryCharge(order.id());
        } catch (ChannelException ex) {
            metrics.channelError(order.provider(), ex.retryable());
            log.info("渠道回查扣款结果失败，保留 PAYING 待下一轮: orderNo={}, retryable={}", paymentOrderId, ex.retryable());
            return ex.retryable() ? SettlementOutcome.STILL_UNKNOWN : SettlementOutcome.UNRESOLVABLE;
        }
        if (found.isEmpty()) {
            log.info("渠道侧暂无可确认的扣款记录，保留 PAYING: orderNo={}, provider={}", paymentOrderId, order.provider());
            return SettlementOutcome.STILL_UNKNOWN;
        }
        PaymentGateway.ChannelCharge result = found.get();
        transactions.executeWithoutResult(status -> applyChargeResult(order.provider(), result));
        PaymentStatus settled = requirePaymentOrder(paymentOrderId).status();
        if (settled == PaymentStatus.SUCCEEDED) {
            log.info("扣款结果由渠道回查确认为成功: orderNo={}, tradeNo={}", paymentOrderId, result.channelTradeNo());
            return SettlementOutcome.SUCCEEDED;
        }
        if (settled == PaymentStatus.FAILED) {
            log.info("扣款结果由渠道回查确认为失败: orderNo={}, reason={}", paymentOrderId, result.failureCode());
            return SettlementOutcome.FAILED;
        }
        return SettlementOutcome.STILL_UNKNOWN;
    }

    @Override
    public String refund(RefundCommand command) {
        ColumnWidths.requireWithin(ColumnWidths.REFUND_ORDER_IDEMPOTENCY_KEY, command.idempotencyKey());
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
            completeRefund(ticket, false, null, "渠道拒绝退款: " + ex.getMessage(), LockScope.API_REFUND);
            throw ex;
        }

        boolean succeeded = "SUCCEEDED".equals(channelRefund.status());
        completeRefund(
                ticket,
                succeeded,
                channelRefund.channelRefundNo(),
                succeeded ? null : "渠道退款失败: " + channelRefund.status(),
                LockScope.API_REFUND);
        return ticket.refundNo();
    }

    /** 阶段二：写退款结果、账本与 Outbox。已终态的退款单直接返回，保证幂等。 */
    private void completeRefund(
            RefundTicket ticket, boolean succeeded, String channelRefundNo, String failureReason, LockScope scope) {
        transactions.executeWithoutResult(
                status -> doCompleteRefund(ticket, succeeded, channelRefundNo, failureReason, scope));
    }

    private void doCompleteRefund(
            RefundTicket ticket, boolean succeeded, String channelRefundNo, String failureReason, LockScope scope) {
        // 加锁读：与退款补账互斥（ADR 0127）；等待有上限（ADR 0135）——这一轮排不上就下一轮，
        // 不能让一张被人占着的单把补偿任务挂死
        lockTimeouts.apply(refundLockTimeoutMs);
        RefundOrder refund;
        try {
            refund = refundOrders
                    .findByIdForUpdate(ticket.refundNo())
                    .orElseThrow(() -> new IllegalStateException("退款单不存在: " + ticket.refundNo()));
        } catch (DataAccessException ex) {
            throw lockTimeouts.translate(ticket.refundNo(), refundLockTimeoutMs, scope, ex);
        }
        if (refund.status() != RefundStatus.PROCESSING) {
            return;
        }

        PaymentOrder payment = requirePaymentOrder(ticket.paymentOrderId());
        Instant now = clock.instant();
        if (succeeded) {
            refund.markSucceeded(channelRefundNo, now);
            payment.applyRefund(refund.amount(), now);
            if (manualEntryEffective("退款", refund.id())) {
                metrics.ledgerPostingSkipped("manual_entry");
            } else {
                ledger.post(PaymentPosting.refundSucceeded(refund.id(), refund.amount(), now));
            }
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
                        ticket,
                        succeeded,
                        result.channelRefundNo(),
                        succeeded ? null : "渠道退款失败: " + result.status(),
                        LockScope.RECOVERY_REFUND);
                recovered++;
            } catch (ChannelException ex) {
                if (!ex.retryable()) {
                    completeRefund(ticket, false, null, "渠道拒绝退款: " + ex.getMessage(), LockScope.RECOVERY_REFUND);
                }
                log.warn(
                        "退款补偿未完成，留待下次重试: refundNo={}, retryable={}, reason={}",
                        refund.id(),
                        ex.retryable(),
                        ex.getMessage());
            } catch (LockTimeoutException ex) {
                // 这张单正被别的操作占着（补账、手动重放、另一个实例的补偿）；跳过它，别拖住整批
                log.warn("退款单被占用，本轮跳过: refundNo={}, reason={}", refund.id(), ex.getMessage());
            } catch (RuntimeException ex) {
                log.warn("退款补偿异常，留待下次重试: refundNo={}, reason={}", refund.id(), ex.getMessage());
            }
        }
        return recovered;
    }

    /**
     * 手动重放卡在 {@code PROCESSING} 的退款单（ADR 0117）。
     * <p>
     * 与补偿任务用同一组参数（原退款单号、原金额、reason 为 {@code null}），渠道幂等保证不会重复退款；
     * 不检查「是否已超处理超时」——手动重放的价值就是不等那 60 秒。并发重放由
     * {@link #doCompleteRefund} 的 {@code PROCESSING} 守卫兜底，不会双重记账。
     */
    @Override
    public RefundReplayOutcome replayRefund(String refundId, String scopeMerchantId) {
        RefundOrder refund =
                refundOrders.findById(refundId).orElseThrow(() -> new NoSuchElementException("退款单不存在: " + refundId));
        requirePaymentOwnership(scopeMerchantId, refund.paymentOrderId());
        if (refund.status() != RefundStatus.PROCESSING) {
            return RefundReplayOutcome.SKIPPED;
        }

        PaymentOrder payment = requirePaymentOrder(refund.paymentOrderId());
        RefundTicket ticket =
                new RefundTicket(refund.id(), refund.paymentOrderId(), payment.provider(), refund.amount(), null);
        PaymentGateway gateway = gateways.require(payment.provider());

        PaymentGateway.ChannelRefund channelRefund;
        try {
            channelRefund =
                    gateway.refund(new PaymentGateway.RefundRequest(payment.id(), refund.id(), refund.amount(), null));
        } catch (ChannelException ex) {
            metrics.channelError(payment.provider(), ex.retryable());
            if (ex.retryable()) {
                log.info("手动重放退款结果仍未知，保持 PROCESSING: refundNo={}, reason={}", refundId, ex.getMessage());
                metrics.refundManualReplay("STILL_PROCESSING");
                return RefundReplayOutcome.STILL_PROCESSING;
            }
            completeRefund(ticket, false, null, "渠道拒绝退款: " + ex.getMessage(), LockScope.CONSOLE_REFUND);
            metrics.refundManualReplay("FAILED");
            return RefundReplayOutcome.FAILED;
        }

        boolean succeeded = "SUCCEEDED".equals(channelRefund.status());
        completeRefund(
                ticket,
                succeeded,
                channelRefund.channelRefundNo(),
                succeeded ? null : "渠道退款失败: " + channelRefund.status(),
                LockScope.CONSOLE_REFUND);
        log.info("手动重放退款完成: refundNo={}, succeeded={}, provider={}", refundId, succeeded, payment.provider());
        metrics.refundManualReplay(succeeded ? "SUCCEEDED" : "FAILED");
        return succeeded ? RefundReplayOutcome.SUCCEEDED : RefundReplayOutcome.FAILED;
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
        // 加锁读：与人工补账互斥，避免「两边都读到对方还没写」各记一张（ADR 0127）
        PaymentOrder order = requirePaymentOrderForUpdate(notification.orderNo());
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
            // 关单后迟到的成功通知：不复活已关闭的单（ADR 0083），只留观测，资金差异交给对账
            if (order.status() == PaymentStatus.CLOSED && notification.succeeded()) {
                log.warn(
                        "已关闭的支付单收到成功通知，保持 CLOSED，差异待对账处置: orderNo={}, provider={}, tradeNo={}",
                        order.id(),
                        provider,
                        notification.channelTradeNo());
                metrics.paymentLateCallback();
            }
            return;
        }

        if (notification.succeeded()) {
            String tradeNo =
                    notification.channelTradeNo() != null ? notification.channelTradeNo() : order.channelTradeNo();
            order.markSucceeded(tradeNo, now);
            if (manualEntryEffective("支付", order.id())) {
                metrics.ledgerPostingSkipped("manual_entry");
            } else {
                ledger.post(PaymentPosting.paymentSucceeded(order.id(), order.amount(), now));
            }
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
     * 人工补账是否已生效（ADR 0126 / 0128）：人工链里存在一张没被红冲的补账凭证。
     *
     * <p>两个条件缺一不可。只看「补账凭证存在」时，红冲后的单会永久失去自动记账——账上被冲成 0、
     * 钱却在渠道，把「双记」换成「漏记」。判的是「账上这块钱还在不在」，与巡检的净借方口径
     * （ADR 0125）同一个定义。</p>
     *
     * <p>只影响记账这一行：状态推进、Outbox 与账单回写照常，渠道回调送达的是资金事实，
     * 与「这张凭证写过没有」是两件事。</p>
     */
    private boolean manualEntryEffective(String targetType, String targetId) {
        // 按业务单取家族而不是拼一个凭证号（ADR 0128）：红冲之后重新补的那张带 #n 序号，
        // 精确匹配 JE-MANUAL-<单号> 会把它当成「已红冲」而漏掉，于是又双记一次。
        String effective = null;
        for (String entryNo : ledger.findEntryNosBySubject(targetId)) {
            if (entryNo.startsWith(PaymentPosting.MANUAL_ENTRY_PREFIX)
                    && !ledger.exists(PaymentPosting.REVERSAL_ENTRY_PREFIX + entryNo)) {
                effective = entryNo;
                break;
            }
        }
        if (effective != null) {
            log.warn("账上已有生效的人工补账凭证，跳过本次自动记账: targetType={}, targetId={}, entryNo={}", targetType, targetId, effective);
            return true;
        }
        return false;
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
        reactivateSubscription(invoice.subscriptionId(), now);
    }

    /**
     * 账单付清即视为订阅恢复：试用或逾期中的订阅回到 {@code ACTIVE}。
     * 已取消或已是 {@code ACTIVE} 时不动，重复回调幂等。
     */
    private void reactivateSubscription(String subscriptionId, Instant now) {
        Optional<Subscription> found = subscriptions.findById(subscriptionId);
        if (found.isEmpty()) {
            log.warn("账单所属订阅不存在，跳过恢复: subscriptionId={}", subscriptionId);
            return;
        }
        Subscription subscription = found.get();
        if (subscription.status() != SubscriptionStatus.TRIALING
                && subscription.status() != SubscriptionStatus.PAST_DUE) {
            return;
        }
        SubscriptionStatus previous = subscription.status();
        subscription.activate(now);
        subscriptions.update(subscription);
        log.info("账单付清，订阅恢复 ACTIVE: subscriptionId={}, from={}", subscriptionId, previous);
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

    /**
     * 关单：先渠道、后本地（ADR 0083）。
     * <p>
     * 顺序刻意与退款相反：关单没有资金流出，先落本地 {@code CLOSED} 会造出「渠道仍可支付、本地已关闭」
     * 的窗口，而迟到的成功回调在 {@code CLOSED} 上不会被接受。渠道拒绝时不改本地状态。
     */
    @Override
    public PaymentDetail closePayment(String merchantId, String paymentOrderId) {
        requirePaymentOwnership(merchantId, paymentOrderId);
        PaymentOrder order = requirePaymentOrder(paymentOrderId);

        // 已收敛到终态：幂等返回，不再打渠道
        if (order.status() == PaymentStatus.FAILED || order.status() == PaymentStatus.CLOSED) {
            return toDetail(order);
        }
        if (order.status() != PaymentStatus.CREATED && order.status() != PaymentStatus.PAYING) {
            throw new PaymentCloseRejectedException("支付单已支付或退款中，不能关单，请走退款: " + paymentOrderId);
        }

        String tradeNo = order.channelTradeNo();
        if (tradeNo != null && !tradeNo.isBlank()) {
            PaymentGateway gateway = gateways.require(order.provider());
            try {
                gateway.close(tradeNo);
            } catch (ChannelException ex) {
                if (ex.retryable()) {
                    throw ex;
                }
                throw new PaymentCloseRejectedException(
                        "渠道拒绝关闭支付单: " + paymentOrderId + "（" + ex.getMessage() + "），请先查询结果或等待渠道通知");
            }
        }

        PaymentDetail detail;
        try {
            detail = transactions.execute(status -> {
                PaymentOrder latest = requirePaymentOrder(paymentOrderId);
                if (latest.status() == PaymentStatus.FAILED || latest.status() == PaymentStatus.CLOSED) {
                    return toDetail(latest);
                }
                latest.close(clock.instant());
                paymentOrders.update(latest);
                return toDetail(latest);
            });
        } catch (IllegalStateTransitionException ex) {
            // 关单与回调并发：回调先拿到结果，单子已不是可关闭状态
            throw new PaymentCloseRejectedException("支付单已获得渠道结果，不能关单: " + paymentOrderId);
        }
        log.info("支付单已关闭: orderNo={}, provider={}, merchant={}", paymentOrderId, order.provider(), merchantId);
        metrics.paymentClosed();
        return detail;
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

    /**
     * 加锁读取支付单（ADR 0127）：回调与人工补账争的是同一行，谁先拿到锁谁先落凭证，
     * 后到者读到的一定是对方的提交结果。只用于已在事务中的回调路径。
     */
    private PaymentOrder requirePaymentOrderForUpdate(String id) {
        return paymentOrders.findByIdForUpdate(id).orElseThrow(() -> new NoSuchElementException("支付单不存在: " + id));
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
