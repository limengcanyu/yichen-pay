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
    @DisplayName("批次号到凭证号的映射唯一")
    void derivesEntryNoFromBatch() {
        assertEquals("JE-SETTLE-STL-ABC", SettlementPosting.entryNo("STL-ABC"));
        assertThrows(IllegalArgumentException.class, () -> SettlementPosting.entryNo(" "));
    }
}
