package io.github.rock.yichen.pay.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.LedgerPort;
import java.time.Instant;
import java.util.Currency;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SettlementPostingTest {

    private static final Currency CNY = Currency.getInstance("CNY");

    @Test
    @DisplayName("出账凭证借商户待结算、贷渠道应收，金额相等")
    void settlesMerchantPayableAgainstChannelReceivable() {
        LedgerPort.JournalEntry entry =
                SettlementPosting.settled("STL-1", Money.ofMinor(31000, CNY), Instant.parse("2026-12-22T02:00:00Z"));

        assertEquals("JE-SETTLE-STL-1", entry.entryNo());
        assertEquals("STL-1", entry.subjectNo(), "结算凭证的 subject_no 写批次号（ADR 0132），按单取家族才能取到它");
        assertEquals(2, entry.lines().size());
        assertEquals(
                ChartOfAccounts.MERCHANT_PAYABLE.code(), entry.lines().get(0).accountCode());
        assertEquals(LedgerPort.Direction.DEBIT, entry.lines().get(0).direction());
        assertEquals(
                ChartOfAccounts.CHANNEL_RECEIVABLE.code(), entry.lines().get(1).accountCode());
        assertEquals(LedgerPort.Direction.CREDIT, entry.lines().get(1).direction());
    }

    @Test
    @DisplayName("零额与负额不能出账")
    void rejectsNonPositiveAmount() {
        Instant now = Instant.parse("2026-12-22T02:00:00Z");
        assertThrows(
                IllegalArgumentException.class, () -> SettlementPosting.settled("STL-1", Money.ofMinor(0, CNY), now));
        assertThrows(
                IllegalArgumentException.class, () -> SettlementPosting.settled("STL-1", Money.ofMinor(-1, CNY), now));
    }

    @Test
    @DisplayName("冲红是出账的镜像：借渠道应收、贷商户待结算，前缀单独一套")
    void reversesPayoutWithMirroredLines() {
        LedgerPort.JournalEntry entry =
                SettlementPosting.reversed("STL-1", Money.ofMinor(31000, CNY), Instant.parse("2026-12-22T03:00:00Z"));

        assertEquals("JE-UNSETTLE-STL-1", entry.entryNo(), "冲红不能落进 JE-SETTLE- 前缀，否则剥不出批次号");
        assertEquals("STL-1", entry.subjectNo(), "冲红与出账同属一个批次，subject_no 必须一致");
        assertEquals(
                ChartOfAccounts.CHANNEL_RECEIVABLE.code(), entry.lines().get(0).accountCode());
        assertEquals(LedgerPort.Direction.DEBIT, entry.lines().get(0).direction());
        assertEquals(
                ChartOfAccounts.MERCHANT_PAYABLE.code(), entry.lines().get(1).accountCode());
        assertEquals(LedgerPort.Direction.CREDIT, entry.lines().get(1).direction());
        assertEquals(Money.ofMinor(31000, CNY), entry.lines().get(0).amount(), "金额与原凭证相等：冲掉多少等于当初付了多少");
    }

    @Test
    @DisplayName("零额与负额不能冲红")
    void rejectsNonPositiveReversalAmount() {
        Instant now = Instant.parse("2026-12-22T03:00:00Z");
        assertThrows(
                IllegalArgumentException.class, () -> SettlementPosting.reversed("STL-1", Money.ofMinor(0, CNY), now));
        assertThrows(
                IllegalArgumentException.class, () -> SettlementPosting.reversed("STL-1", Money.ofMinor(-1, CNY), now));
        assertThrows(IllegalArgumentException.class, () -> SettlementPosting.reversalEntryNo(" "));
    }

    @Test
    @DisplayName("批次号到凭证号的映射唯一")
    void derivesEntryNoFromBatch() {
        assertEquals("JE-SETTLE-STL-ABC", SettlementPosting.entryNo("STL-ABC"));
        assertThrows(IllegalArgumentException.class, () -> SettlementPosting.entryNo(" "));
    }
}
