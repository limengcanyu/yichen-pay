package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.LedgerPort;
import io.github.rock.yichen.pay.ledger.PaymentPosting;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.Currency;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 自动记账避让已生效的补账凭证（ADR 0126）。
 *
 * <p>M81 只拦了「先回调、后补账」一个方向；反方向（先补账、渠道后回调成功）在 {@code applyNotification}
 * 里没有守卫，同一笔钱会以 {@code JE-MANUAL-} 与 {@code JE-PAY-} 各记一次，账上变成 200 并把商户待结算
 * 净额一起抬高。这里钉住四件事：补账生效时不再自动记账、红冲之后允许自动记账（净额口径）、
 * 没有人工凭证时照常记账、退款侧同样避让。</p>
 *
 * <p>构造尽量走真实路径：人工补账的记账动作直接用 {@link PaymentPosting#manualSettledPayment} 写端口
 * （补账服务做的就是这一件事），回调与退款重放走 HTTP / 应用服务，避免用 SQL 伪造状态掩盖真正的
 * 判定逻辑。</p>
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.payment.recover.after-hours=24",
            "yichen.payment.recover.window-days=7"
        })
class ManualEntryAutoPostingIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String MERCHANT_ID = "MRC-M83-2";
    private static final String CNY = "CNY";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private LedgerPort ledger;

    @Autowired
    private PaymentApplicationService service;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private Clock clock;

    @BeforeEach
    void seedMerchant() {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, 'm83-2', '自动记账避让商户', 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", MERCHANT_ID)
                .update();
    }

    @Test
    @DisplayName("补账生效后渠道回调成功：只留 JE-MANUAL-，不再写 JE-PAY-")
    void callbackAfterManualEntryDoesNotDoublePost() {
        String paymentId = createPayingPayment(19_900);
        postManualPaymentEntry(paymentId, 19_900);
        double before = skippedCount();

        ResponseEntity<String> response = notifySucceeded(paymentId);
        assertEquals(200, response.getStatusCode().value(), response.getBody());

        assertEquals("SUCCEEDED", paymentStatus(paymentId), "状态推进不能因为账已记过而丢掉");
        assertEquals(0, entryCount("JE-PAY-" + paymentId), "账上已有这笔钱，不能再写一张自动凭证");
        assertEquals(1, entryCount("JE-MANUAL-" + paymentId));
        assertEquals(19_900L, netDebit1101(paymentId), "1101 净额仍是一笔单据金额，不是 200");
        assertEquals(before + 1, skippedCount(), "避让要留痕，否则事后分不清是避让还是漏记");
    }

    @Test
    @DisplayName("补账已被红冲后回调成功：自动凭证照写，账上补回这笔钱")
    void callbackAfterReversalRestoresPosting() {
        String paymentId = createPayingPayment(19_900);
        LedgerPort.JournalEntry manual = postManualPaymentEntry(paymentId, 19_900);
        ledger.post(PaymentPosting.reversal(manual, clock.instant()));
        assertEquals(0L, netDebit1101(paymentId), "红冲后账上归零");

        ResponseEntity<String> response = notifySucceeded(paymentId);
        assertEquals(200, response.getStatusCode().value());

        assertEquals("SUCCEEDED", paymentStatus(paymentId));
        assertEquals(1, entryCount("JE-PAY-" + paymentId), "红冲后悔避让会让钱永久漏记");
        assertEquals(19_900L, netDebit1101(paymentId), "人工 - 红冲 + 自动 = 单据金额");
    }

    @Test
    @DisplayName("没有人工凭证时回调照常记账（防回归）")
    void callbackWithoutManualEntryPostsAsBefore() {
        String paymentId = createPayingPayment(19_900);
        double before = skippedCount();

        ResponseEntity<String> plain = notifySucceeded(paymentId);
        assertEquals(200, plain.getStatusCode().value(), plain.getBody());

        assertEquals(1, entryCount("JE-PAY-" + paymentId));
        assertEquals(0, entryCount("JE-MANUAL-" + paymentId));
        assertEquals(19_900L, netDebit1101(paymentId));
        assertEquals(before, skippedCount(), "没补账就不该发生避让");
    }

    @Test
    @DisplayName("退款侧同样避让：补账生效后渠道退款成功不再写 JE-REFUND-")
    void refundReplayAfterManualEntryDoesNotDoublePost() {
        String paymentId = insertRefundingPayment(10_000);
        String refundId = insertProcessingRefund(paymentId, 4_500);
        LedgerPort.JournalEntry manual = PaymentPosting.manualSettledRefund(
                refundId, Money.ofMinor(4_500, Currency.getInstance(CNY)), clock.instant());
        ledger.post(manual);
        double before = skippedCount();

        PaymentApplicationService.RefundReplayOutcome outcome = service.replayRefund(refundId, null);

        assertEquals(PaymentApplicationService.RefundReplayOutcome.SUCCEEDED, outcome);
        assertEquals("SUCCEEDED", refundStatus(refundId));
        assertEquals(0, entryCount("JE-REFUND-" + refundId), "退款补账已生效，不重复记");
        assertEquals(1, entryCount("JE-MANUAL-" + refundId));
        assertEquals(4_500L, netDebit2201(refundId), "2201 净借方仍是退款金额一笔");
        assertEquals(before + 1, skippedCount());
    }

    // ---- 构造与断言辅助 ----

    private LedgerPort.JournalEntry postManualPaymentEntry(String paymentId, long amountMinor) {
        LedgerPort.JournalEntry entry = PaymentPosting.manualSettledPayment(
                paymentId, Money.ofMinor(amountMinor, Currency.getInstance(CNY)), clock.instant());
        ledger.post(entry);
        return entry;
    }

    private ResponseEntity<String> notifySucceeded(String paymentId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        return rest.postForEntity(
                "/api/notifications/fake",
                new HttpEntity<>("orderNo=" + paymentId + "&status=SUCCEEDED", headers),
                String.class);
    }

    /** 1101 上的净借方：候选凭证共四项，红冲把借方翻成贷方，所以按方向求和就是账上净额。 */
    private long netDebit1101(String paymentId) {
        return netDebit("1101", paymentId);
    }

    private long netDebit2201(String refundId) {
        return netDebit("2201", refundId);
    }

    private long netDebit(String account, String id) {
        return jdbc.sql(
                        """
                        SELECT COALESCE(SUM(CASE WHEN direction = 'DEBIT' THEN amount_minor
                                                ELSE -amount_minor END), 0)
                        FROM journal_line
                        WHERE account_code = :account
                          AND entry_no IN (:pay, :manual, :revPay, :revManual)
                        """)
                .param("account", account)
                .param("pay", PaymentPosting.PAYMENT_ENTRY_PREFIX + id)
                .param("manual", PaymentPosting.MANUAL_ENTRY_PREFIX + id)
                .param("revPay", PaymentPosting.REVERSAL_ENTRY_PREFIX + PaymentPosting.PAYMENT_ENTRY_PREFIX + id)
                .param("revManual", PaymentPosting.REVERSAL_ENTRY_PREFIX + PaymentPosting.MANUAL_ENTRY_PREFIX + id)
                .query(Long.class)
                .single();
    }

    private double skippedCount() {
        var counter = meterRegistry
                .find("yichen.ledger.posting_skipped")
                .tag("reason", "manual_entry")
                .counter();
        return counter == null ? 0d : counter.count();
    }

    private int entryCount(String entryNo) {
        return jdbc.sql("SELECT COUNT(*) FROM journal_entry WHERE entry_no = :no")
                .param("no", entryNo)
                .query(Long.class)
                .single()
                .intValue();
    }

    private String paymentStatus(String paymentId) {
        return jdbc.sql("SELECT status FROM payment_order WHERE id = :id")
                .param("id", paymentId)
                .query(String.class)
                .single();
    }

    private String refundStatus(String refundId) {
        return jdbc.sql("SELECT status FROM refund_order WHERE id = :id")
                .param("id", refundId)
                .query(String.class)
                .single();
    }

    /**
     * 走真实创建让假渠道记住这张单（否则通知里带不出渠道交易号），再推进成 {@code PAYING}：
     * 这正是「渠道已受理、回调还没到」的悬置窗口，补账就发生在这里。
     */
    private String createPayingPayment(long amountMinor) {
        String id = service.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null,
                "M-" + UUID.randomUUID(),
                Money.ofMinor(amountMinor, Currency.getInstance(CNY)),
                "自动记账避让",
                "IDEM-" + UUID.randomUUID()));
        jdbc.sql("UPDATE payment_order SET status = 'PAYING', updated_at = now() WHERE id = :id")
                .param("id", id)
                .update();
        return id;
    }

    private String insertRefundingPayment(long amountMinor) {
        String orderNo = "PO-M83-2-RF-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,"
                        + " amount_minor, currency, status, provider, channel_trade_no,"
                        + " refunded_minor, failure_reason, created_at, updated_at, invoice_id)"
                        + " VALUES (:id, :merchantId, :orderNo, :idem, :amount, 'CNY', 'REFUNDING', 'fake', :tradeNo,"
                        + " 0, NULL, now(), now(), NULL)")
                .param("id", orderNo)
                .param("merchantId", MERCHANT_ID)
                .param("orderNo", orderNo)
                .param("idem", "IDEM-" + UUID.randomUUID())
                .param("amount", amountMinor)
                .param("tradeNo", "CH-" + UUID.randomUUID())
                .update();
        return orderNo;
    }

    private String insertProcessingRefund(String paymentId, long amountMinor) {
        String refundId = "RF-M83-2-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO refund_order (id, payment_order_id, idempotency_key, amount_minor, currency,"
                        + " status, channel_refund_no, failure_reason, created_at, updated_at)"
                        + " VALUES (:id, :paymentId, :idem, :amount, 'CNY', 'PROCESSING', NULL, NULL, now(), now())")
                .param("id", refundId)
                .param("paymentId", paymentId)
                .param("idem", "RIDEM-" + UUID.randomUUID())
                .param("amount", amountMinor)
                .update();
        return refundId;
    }
}
