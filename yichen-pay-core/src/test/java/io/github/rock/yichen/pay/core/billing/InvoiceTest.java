package io.github.rock.yichen.pay.core.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.IllegalStateTransitionException;
import java.time.Duration;
import java.time.Instant;
import java.util.Currency;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InvoiceTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final Instant NOW = Instant.parse("2026-12-04T00:00:00Z");
    private static final Instant PERIOD_START = NOW;
    private static final Instant PERIOD_END = NOW.plus(Duration.ofDays(30));
    private static final Instant DUE_AT = NOW.plus(Duration.ofDays(7));

    @Test
    @DisplayName("新建账单处于 DRAFT")
    void createsInDraftState() {
        Invoice invoice = newInvoice();

        assertEquals(InvoiceStatus.DRAFT, invoice.status());
        assertEquals("SUB-1", invoice.subscriptionId());
        assertNull(invoice.issuedAt());
    }

    @Test
    @DisplayName("出账后账单进入 OPEN")
    void issuesToOpen() {
        Invoice invoice = newInvoice();

        invoice.issue(NOW.plus(Duration.ofHours(1)));

        assertEquals(InvoiceStatus.OPEN, invoice.status());
        assertEquals(NOW.plus(Duration.ofHours(1)), invoice.issuedAt());
    }

    @Test
    @DisplayName("账单支付成功后进入 PAID 并记录支付单号")
    void paysOpenInvoice() {
        Invoice invoice = issuedInvoice();

        invoice.markPaid("PO-1", DUE_AT);

        assertEquals(InvoiceStatus.PAID, invoice.status());
        assertEquals("PO-1", invoice.paymentOrderId());
        assertEquals(DUE_AT, invoice.paidAt());
        assertTrue(invoice.status().isTerminal());
        assertThrows(IllegalStateTransitionException.class, () -> invoice.voidInvoice("重复操作", DUE_AT));
    }

    @Test
    @DisplayName("DRAFT 不能直接支付")
    void rejectsPayingDraft() {
        Invoice invoice = newInvoice();

        assertThrows(IllegalStateTransitionException.class, () -> invoice.markPaid("PO-1", NOW));
        assertEquals(InvoiceStatus.DRAFT, invoice.status());
        assertNull(invoice.paymentOrderId());
    }

    @Test
    @DisplayName("账单可作废并记录原因")
    void voidsOpenInvoice() {
        Invoice invoice = issuedInvoice();

        invoice.voidInvoice("重复出账", DUE_AT);

        assertEquals(InvoiceStatus.VOID, invoice.status());
        assertEquals("重复出账", invoice.voidReason());
        assertTrue(invoice.status().isTerminal());
    }

    @Test
    @DisplayName("账单金额必须大于 0")
    void rejectsNonPositiveAmount() {
        assertThrows(
                IllegalArgumentException.class,
                () -> Invoice.create("INV-1", "SUB-1", Money.ofMinor(0, CNY), PERIOD_START, PERIOD_END, DUE_AT, NOW));
    }

    @Test
    @DisplayName("账期结束时间必须晚于开始时间")
    void rejectsInvalidPeriod() {
        assertThrows(
                IllegalArgumentException.class,
                () -> Invoice.create(
                        "INV-1", "SUB-1", Money.ofMinor(9_900, CNY), PERIOD_START, PERIOD_START, DUE_AT, NOW));
    }

    @Test
    @DisplayName("支付单号不能为空")
    void rejectsBlankPaymentOrderId() {
        Invoice invoice = issuedInvoice();

        assertThrows(IllegalArgumentException.class, () -> invoice.markPaid(" ", DUE_AT));
        assertEquals(InvoiceStatus.OPEN, invoice.status());
    }

    @Test
    @DisplayName("草稿账单可以直接作废")
    void voidsDraftInvoice() {
        Invoice invoice = newInvoice();

        invoice.voidInvoice("重复创建", NOW);

        assertEquals(InvoiceStatus.VOID, invoice.status());
        assertEquals("重复创建", invoice.voidReason());
    }

    @Test
    @DisplayName("已支付账单拒绝出账、重复支付与作废")
    void paidInvoiceRejectsFurtherTransitions() {
        Invoice invoice = issuedInvoice();
        invoice.markPaid("PO-1", DUE_AT);

        assertThrows(IllegalStateTransitionException.class, () -> invoice.issue(DUE_AT));
        assertThrows(IllegalStateTransitionException.class, () -> invoice.markPaid("PO-2", DUE_AT));
        assertThrows(IllegalStateTransitionException.class, () -> invoice.voidInvoice("作废", DUE_AT));
    }

    @Test
    @DisplayName("已作废账单不能支付")
    void voidedInvoiceRejectsPayment() {
        Invoice invoice = issuedInvoice();
        invoice.voidInvoice("重复出账", DUE_AT);

        assertThrows(IllegalStateTransitionException.class, () -> invoice.markPaid("PO-1", DUE_AT));
    }

    @Test
    @DisplayName("重复出账被拒绝且保留首次出账时间")
    void rejectsIssuingTwice() {
        Invoice invoice = issuedInvoice();
        Instant firstIssuedAt = invoice.issuedAt();

        assertThrows(IllegalStateTransitionException.class, () -> invoice.issue(DUE_AT));

        assertEquals(firstIssuedAt, invoice.issuedAt());
        assertEquals(InvoiceStatus.OPEN, invoice.status());
    }

    @Test
    @DisplayName("作废原因不能为空")
    void rejectsBlankVoidReason() {
        Invoice invoice = issuedInvoice();

        assertThrows(IllegalArgumentException.class, () -> invoice.voidInvoice(" ", DUE_AT));
        assertEquals(InvoiceStatus.OPEN, invoice.status());
    }

    @Test
    @DisplayName("账单必须关联订阅")
    void rejectsBlankSubscriptionId() {
        assertThrows(
                IllegalArgumentException.class,
                () -> Invoice.create("INV-1", " ", Money.ofMinor(9_900, CNY), PERIOD_START, PERIOD_END, DUE_AT, NOW));
    }

    private Invoice newInvoice() {
        return Invoice.create("INV-1", "SUB-1", Money.ofMinor(9_900, CNY), PERIOD_START, PERIOD_END, DUE_AT, NOW);
    }

    private Invoice issuedInvoice() {
        Invoice invoice = newInvoice();
        invoice.issue(NOW.plus(Duration.ofHours(1)));
        return invoice;
    }
}
