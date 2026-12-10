package io.github.rock.yichen.pay.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.LedgerPort;
import java.time.Instant;
import java.util.Currency;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PaymentPostingTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final Instant NOW = Instant.parse("2026-12-04T00:00:00Z");

    @Test
    @DisplayName("支付成功：借渠道应收、贷商户待结算")
    void paymentEntryUsesCorrectAccounts() {
        LedgerPort.JournalEntry entry = PaymentPosting.paymentSucceeded("PO-1", Money.ofMinor(1_000, CNY), NOW);

        assertEquals("JE-PAY-PO-1", entry.entryNo());
        assertEquals(2, entry.lines().size());
        assertEquals("1101", entry.lines().get(0).accountCode());
        assertEquals(LedgerPort.Direction.DEBIT, entry.lines().get(0).direction());
        assertEquals("2201", entry.lines().get(1).accountCode());
        assertEquals(LedgerPort.Direction.CREDIT, entry.lines().get(1).direction());
    }

    @Test
    @DisplayName("退款成功：方向与支付相反")
    void refundEntryReversesAccounts() {
        LedgerPort.JournalEntry entry = PaymentPosting.refundSucceeded("RF-1", Money.ofMinor(400, CNY), NOW);

        assertEquals("JE-REFUND-RF-1", entry.entryNo());
        assertEquals("2201", entry.lines().get(0).accountCode());
        assertEquals(LedgerPort.Direction.DEBIT, entry.lines().get(0).direction());
        assertEquals("1101", entry.lines().get(1).accountCode());
        assertEquals(LedgerPort.Direction.CREDIT, entry.lines().get(1).direction());
    }

    @Test
    @DisplayName("凭证号由业务单号推导，可重复调用")
    void entryNoIsDeterministic() {
        String first = PaymentPosting.paymentSucceeded("PO-9", Money.ofMinor(100, CNY), NOW)
                .entryNo();
        String second = PaymentPosting.paymentSucceeded("PO-9", Money.ofMinor(100, CNY), NOW)
                .entryNo();

        assertEquals(first, second);
    }
}
