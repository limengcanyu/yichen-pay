package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.ledger.PaymentPosting;
import java.util.Currency;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;

/**
 * 红冲之后重新补账（ADR 0128）。
 *
 * <p>M81 的补账凭证号固定为 {@code JE-MANUAL-<单号>}，红冲不改「账上有没有凭证」，
 * 于是红冲之后想重新补，接口一律 409，运营只能改库。现在人工凭证允许序号化
 * （{@code #2}、{@code #3}），判定改成「人工链里还有没有生效的一张」。</p>
 *
 * <p>这里同时钉住 ADR 0128 承诺的两条后果：重新补账之后渠道再回调仍然避让（{@code #2} 不会被
 * 当成「已红冲」漏判），而红冲之后回调不再避让（人工那张净额被冲成 0，自动凭证正好把账补回来）。</p>
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.payment.recover.after-hours=24",
            "yichen.payment.recover.window-days=7"
        })
class ManualEntryReentryIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final long AMOUNT = 19_900L;
    private static final String CNY = "CNY";

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PaymentApplicationService service;

    @Autowired
    private ManualLedgerEntryService manualLedgerEntryService;

    @Autowired
    private LedgerReversalService ledgerReversalService;

    @Test
    @DisplayName("补账 → 红冲 → 重新补账：凭证号加 #2，账上净额回到单据金额")
    void reentryAfterReversalRestoresNetAmount() {
        String paymentId = createPayingPayment();
        String reviewId = insertSettledReview(paymentId);

        String first = manualLedgerEntryService.post(reviewId).entryNo();
        assertEquals(PaymentPosting.MANUAL_ENTRY_PREFIX + paymentId, first);

        String reversal = ledgerReversalService.reverse(first, "补错了渠道").entryNo();
        assertEquals(PaymentPosting.REVERSAL_ENTRY_PREFIX + first, reversal);
        assertEquals(0, netDebit(paymentId), "红冲之后该单在 1101 上不再有钱");

        String second = manualLedgerEntryService.post(reviewId).entryNo();
        assertEquals(PaymentPosting.manualEntryNo(paymentId, 2), second);
        assertTrue(second.endsWith("#2"), "重新补账的凭证号要带序号");

        assertEquals(AMOUNT, netDebit(paymentId), "补 → 冲 → 再补，净额回到单据金额");
        assertEquals(3, entryCount(paymentId), "账上留下三张凭证，链条可追");
    }

    @Test
    @DisplayName("重新补账之后渠道再回调：仍然避让，不写第二张自动凭证")
    void autoPostingStillAvoidsAfterReentry() {
        String paymentId = createPayingPayment();
        String reviewId = insertSettledReview(paymentId);
        String first = manualLedgerEntryService.post(reviewId).entryNo();
        ledgerReversalService.reverse(first, "补错了金额口径");
        manualLedgerEntryService.post(reviewId);

        service.handleNotification("fake", "orderNo=" + paymentId + "&status=SUCCEEDED", Map.of());

        assertEquals(0, entryCountOf(paymentId, PaymentPosting.PAYMENT_ENTRY_PREFIX), "#2 是生效凭证，不能当成已红冲");
        assertEquals(AMOUNT, netDebit(paymentId));
        assertEquals("SUCCEEDED", paymentStatus(paymentId), "状态推进不因避让而落后");
    }

    @Test
    @DisplayName("红冲之后渠道回调：不再避让，自动凭证把账补回来")
    void autoPostingResumesAfterReversal() {
        String paymentId = createPayingPayment();
        String reviewId = insertSettledReview(paymentId);
        String first = manualLedgerEntryService.post(reviewId).entryNo();
        ledgerReversalService.reverse(first, "线下其实没结");

        service.handleNotification("fake", "orderNo=" + paymentId + "&status=SUCCEEDED", Map.of());

        assertEquals(1, entryCountOf(paymentId, PaymentPosting.PAYMENT_ENTRY_PREFIX));
        assertEquals(AMOUNT, netDebit(paymentId), "人工净额已归零，自动凭证正好补回一次");
    }

    @Test
    @DisplayName("已有生效的补账凭证时再补：409，先红冲才能重补")
    void reentryRejectedWhileLiveEntryExists() {
        String paymentId = createPayingPayment();
        String reviewId = insertSettledReview(paymentId);
        manualLedgerEntryService.post(reviewId);

        ResponseStatusException conflict =
                assertThrows(ResponseStatusException.class, () -> manualLedgerEntryService.post(reviewId));
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        assertEquals(1, entryCount(paymentId));
    }

    // ---- 构造与断言辅助 ----

    /** 走真实创建让假渠道记住这张单（回调才带得出渠道交易号），再推进成 {@code PAYING}。 */
    private String createPayingPayment() {
        String id = service.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null,
                "M-" + UUID.randomUUID(),
                Money.ofMinor(AMOUNT, Currency.getInstance(CNY)),
                "补账重新入账",
                "IDEM-" + UUID.randomUUID()));
        jdbc.sql("UPDATE payment_order SET status = 'PAYING', updated_at = now() WHERE id = :id")
                .param("id", id)
                .update();
        return id;
    }

    private String insertSettledReview(String paymentId) {
        return jdbc.sql(
                        """
                        INSERT INTO manual_review (target_type, target_id, conclusion, note, actor, created_at)
                        VALUES ('PAYMENT', :targetId, 'MANUAL_SETTLED', '线下已打款', 'tester', now())
                        RETURNING id
                        """)
                .param("targetId", paymentId)
                .query(Long.class)
                .single()
                .toString();
    }

    /** 该单在渠道应收（1101）上的净借方：正数说明钱在账上，0 说明全被红冲。 */
    private long netDebit(String paymentId) {
        return jdbc.sql(
                        """
                        SELECT COALESCE(SUM(CASE WHEN jl.direction = 'DEBIT' THEN jl.amount_minor
                                                 ELSE -jl.amount_minor END), 0)
                        FROM journal_entry je
                        JOIN journal_line jl ON jl.entry_no = je.entry_no
                        WHERE je.subject_no = :subjectNo AND jl.account_code = '1101'
                        """)
                .param("subjectNo", paymentId)
                .query(Long.class)
                .single();
    }

    private int entryCount(String paymentId) {
        return jdbc.sql("SELECT COUNT(*) FROM journal_entry WHERE subject_no = :subjectNo")
                .param("subjectNo", paymentId)
                .query(Long.class)
                .single()
                .intValue();
    }

    private int entryCountOf(String paymentId, String prefix) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM journal_entry
                        WHERE subject_no = :subjectNo AND entry_no LIKE :like
                        """)
                .param("subjectNo", paymentId)
                .param("like", prefix + "%")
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
}
