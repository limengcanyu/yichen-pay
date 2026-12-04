package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.money.Money;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Currency;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LedgerJournalEntryTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final Instant NOW = Instant.parse("2026-12-04T00:00:00Z");

    @Test
    @DisplayName("借贷相等的凭证可以入账")
    void acceptsBalancedEntry() {
        LedgerPort.JournalEntry entry = new LedgerPort.JournalEntry(
                "JE-1",
                List.of(debit(1_000), credit(1_000)),
                NOW);

        assertEquals(2, entry.lines().size());
    }

    @Test
    @DisplayName("借贷不平衡的凭证被拒绝")
    void rejectsUnbalancedEntry() {
        assertThrows(IllegalArgumentException.class, () -> new LedgerPort.JournalEntry(
                "JE-2",
                List.of(debit(1_000), credit(999)),
                NOW));
    }

    @Test
    @DisplayName("少于两条分录的凭证被拒绝")
    void rejectsSingleLineEntry() {
        assertThrows(IllegalArgumentException.class, () -> new LedgerPort.JournalEntry(
                "JE-3",
                List.of(debit(1_000)),
                NOW));
    }

    @Test
    @DisplayName("金额为 0 的分录被拒绝")
    void rejectsZeroAmountLine() {
        assertThrows(IllegalArgumentException.class,
                () -> new LedgerPort.LedgerLine("1001", LedgerPort.Direction.DEBIT, Money.ofMinor(0, CNY)));
    }

    private LedgerPort.LedgerLine debit(long amount) {
        return new LedgerPort.LedgerLine("1001", LedgerPort.Direction.DEBIT, Money.ofMinor(amount, CNY));
    }

    private LedgerPort.LedgerLine credit(long amount) {
        return new LedgerPort.LedgerLine("2001", LedgerPort.Direction.CREDIT, Money.ofMinor(amount, CNY));
    }
}
