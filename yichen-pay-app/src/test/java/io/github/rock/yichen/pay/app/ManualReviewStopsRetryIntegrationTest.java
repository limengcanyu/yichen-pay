package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.core.payment.PaymentOrder;
import io.github.rock.yichen.pay.core.payment.RefundOrder;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
import io.github.rock.yichen.pay.core.port.RefundOrderRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 终局结案退出自动重放（ADR 0121）。
 *
 * <p>四条候选 SQL 原先只认单据状态，人标了「渠道确实没有这笔」或「线下已处理」之后，Job 仍会把它
 * 拾起来重放——轻则白折腾渠道，重则用过期幂等键再扣一次钱。本类直接对仓储方法断言候选集的变化，
 * 不走 HTTP：判定发生在 SQL 里，接口签名没变。</p>
 *
 * <p>同时对「计数口径不跟着变」留一条断言：{@code countUnknownChargesBefore} 度量积压规模，
 * 不度量「该不该自动处理」，结案不该让它掉下来。</p>
 */
@SpringBootTest(
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.billing.scheduler-enabled=false"
        })
class ManualReviewStopsRetryIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String MERCHANT_ID = "MRC-STOPS-RETRY";

    @Autowired
    private PaymentOrderRepository paymentOrders;

    @Autowired
    private RefundOrderRepository refundOrders;

    @Autowired
    private JdbcClient jdbc;

    /** 候选查询的时间基准取「未来」，让所有 backlog 单都满足 `updated_at < before`。 */
    private final Instant farFuture = Instant.now().plusSeconds(3600);

    @BeforeEach
    void seedMerchant() {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, 'stops-retry', '终局停重放商户', 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", MERCHANT_ID)
                .update();
    }

    @Test
    @DisplayName("退款卡单被终局结案后退出重放候选，撤销后自然回归")
    void terminalRefundLeavesRecoveryCandidates() {
        String refundId = insertProcessingRefund();
        assertTrue(staleRefundIds().contains(refundId), "未结案时正常进候选");

        long reviewId = mark("REFUND", refundId, ManualReviewConclusions.MANUAL_SETTLED);
        assertFalse(staleRefundIds().contains(refundId), "线下已处理，不该每 60 秒再退一次");

        revoke(reviewId);
        assertTrue(staleRefundIds().contains(refundId), "撤销不需要补偿任务，条件不成立即回候选");
    }

    @Test
    @DisplayName("观察性结论不阻断重放：渠道已受理时重放幂等、能让本地收敛")
    void observationalConclusionKeepsRetrying() {
        String refundId = insertProcessingRefund();
        String paymentId = insertParkedPayment(null);

        mark("REFUND", refundId, ManualReviewConclusions.CHANNEL_CONFIRMED);
        mark("PAYMENT", paymentId, ManualReviewConclusions.OTHER);

        assertTrue(staleRefundIds().contains(refundId), "CHANNEL_CONFIRMED 要继续重放等回写");
        assertTrue(recoverablePaymentIds().contains(paymentId), "OTHER 没有证据支持停");
    }

    @Test
    @DisplayName("支付悬置与扣款未知被终局结案后都退出候选，积压计数不受影响")
    void terminalPaymentLeavesAllPaymentCandidates() {
        String plainPaymentId = insertParkedPayment(null);
        String invoiceId = insertOpenInvoice();
        String unknownChargeId = insertParkedPayment(invoiceId);

        assertTrue(recoverablePaymentIds().contains(plainPaymentId));
        assertTrue(unknownChargeIds().contains(unknownChargeId));
        assertTrue(parkedUnknownChargeIds().contains(unknownChargeId));
        assertEquals(1, paymentOrders.countUnknownChargesBefore(farFuture), "结案前积压一张扣款未知单");

        mark("PAYMENT", plainPaymentId, ManualReviewConclusions.CHANNEL_ABSENT);
        mark("PAYMENT", unknownChargeId, ManualReviewConclusions.MANUAL_SETTLED);

        assertFalse(recoverablePaymentIds().contains(plainPaymentId), "渠道确认无此单，重放永远无解");
        assertFalse(unknownChargeIds().contains(unknownChargeId), "线下已处理，窗口内也不能再重放");
        assertFalse(parkedUnknownChargeIds().contains(unknownChargeId), "窗口外回查同样不必再碰");
        assertEquals(1, paymentOrders.countUnknownChargesBefore(farFuture), "积压度量的是「还有多少单在等」，结案不该让它掉下来");
    }

    private List<String> staleRefundIds() {
        return refundOrders.findStaleProcessing(farFuture, 50).stream()
                .map(RefundOrder::id)
                .toList();
    }

    private List<String> recoverablePaymentIds() {
        // 窗口下界取很早，覆盖普通支付悬置重放的 `updated_at > after` 条件
        return paymentOrders.findRecoverablePayments(farFuture, Instant.EPOCH, 50).stream()
                .map(PaymentOrder::id)
                .toList();
    }

    private List<String> unknownChargeIds() {
        return paymentOrders.findUnknownCharges(Instant.EPOCH, farFuture, 50).stream()
                .map(PaymentOrder::id)
                .toList();
    }

    private List<String> parkedUnknownChargeIds() {
        return paymentOrders.findParkedUnknownCharges(farFuture, 50).stream()
                .map(PaymentOrder::id)
                .toList();
    }

    private long mark(String targetType, String targetId, String conclusion) {
        return jdbc.sql(
                        """
                        INSERT INTO manual_review (target_type, target_id, conclusion, note, actor, created_at)
                        VALUES (:targetType, :targetId, :conclusion, '', 'tester', now())
                        RETURNING id
                        """)
                .param("targetType", targetType)
                .param("targetId", targetId)
                .param("conclusion", conclusion)
                .query(Long.class)
                .single();
    }

    private void revoke(long reviewId) {
        jdbc.sql("UPDATE manual_review SET revoked_at = now(), revoked_by = 'tester', revoke_reason = '核错了'"
                        + " WHERE id = :id")
                .param("id", reviewId)
                .update();
    }

    /** 一张停在 PROCESSING 的退款单 + 已成功的父单。 */
    private String insertProcessingRefund() {
        String paymentId = "PO-STOPS-PAID-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,"
                        + " amount_minor, currency, status, provider, channel_trade_no,"
                        + " refunded_minor, failure_reason, created_at, updated_at, invoice_id)"
                        + " VALUES (:id, :merchantId, :orderNo, :idem, 10000, 'CNY', 'REFUNDING', 'fake', :tradeNo,"
                        + " 0, NULL, now(), now(), NULL)")
                .param("id", paymentId)
                .param("merchantId", MERCHANT_ID)
                .param("orderNo", paymentId)
                .param("idem", "IDEM-" + UUID.randomUUID())
                .param("tradeNo", "CH-" + UUID.randomUUID())
                .update();
        String refundId = "RF-STOPS-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO refund_order (id, payment_order_id, idempotency_key, amount_minor, currency,"
                        + " status, channel_refund_no, failure_reason, created_at, updated_at)"
                        + " VALUES (:id, :paymentId, :idem, 5000, 'CNY', 'PROCESSING', NULL, NULL, now(), now())")
                .param("id", refundId)
                .param("paymentId", paymentId)
                .param("idem", "RIDEM-" + UUID.randomUUID())
                .update();
        return refundId;
    }

    /**
     * 一张停在 PAYING 的支付单。
     *
     * @param invoiceId 非空表示扣款未知（账单扣款，重放会真的扣钱）；为空表示普通支付悬置
     */
    private String insertParkedPayment(String invoiceId) {
        String orderNo = "PO-STOPS-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,"
                        + " amount_minor, currency, status, provider, channel_trade_no,"
                        + " refunded_minor, failure_reason, created_at, updated_at, invoice_id)"
                        + " VALUES (:id, :merchantId, :orderNo, :idem, 9900, 'CNY', 'PAYING', 'fake', NULL,"
                        + " 0, NULL, now(), now(), :invoiceId)")
                .param("id", orderNo)
                .param("merchantId", MERCHANT_ID)
                .param("orderNo", orderNo)
                .param("idem", "IDEM-" + UUID.randomUUID())
                .param("invoiceId", invoiceId)
                .update();
        return orderNo;
    }

    /** 造一条 OPEN 账单（订阅 + 账单各一行），只用来给扣款单一个 `invoice_id`。 */
    private String insertOpenInvoice() {
        String subscriptionId = "SUB-STOPS-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO subscription (id, merchant_id, customer_id, plan_code, amount_minor, currency,"
                        + " status, current_period_start, current_period_end, trial_end,"
                        + " cancel_at_period_end, created_at, updated_at)"
                        + " VALUES (:id, :merchantId, :customerId, 'PRO', 9900, 'CNY', 'ACTIVE',"
                        + " now() - interval '1 day', now() + interval '29 days', now() + interval '14 days',"
                        + " false, now(), now())")
                .param("id", subscriptionId)
                .param("merchantId", MERCHANT_ID)
                .param("customerId", "C-" + UUID.randomUUID())
                .update();
        String invoiceId = "INV-STOPS-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO invoice (id, subscription_id, amount_minor, currency, status,"
                        + " period_start, period_end, due_at, created_at, updated_at)"
                        + " VALUES (:id, :subscriptionId, 9900, 'CNY', 'OPEN',"
                        + " now() - interval '1 day', now() + interval '29 days', now() + interval '7 days',"
                        + " now(), now())")
                .param("id", invoiceId)
                .param("subscriptionId", subscriptionId)
                .update();
        return invoiceId;
    }
}
