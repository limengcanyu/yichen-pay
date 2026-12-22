package io.github.rock.yichen.pay.core.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.core.payment.IllegalStateTransitionException;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 结算批次状态机与冲红（ADR 0095）：出账之后只有冲红一条路，且同一张凭证只能冲一次。 */
class SettlementBatchTest {

    private static final Instant NOW = Instant.parse("2026-12-22T02:00:00Z");

    @Test
    @DisplayName("冲红只允许从已出账发起：DRAFT 与 CONFIRMED 都被状态机拒绝")
    void reversesOnlyFromSettled() {
        SettlementBatch draft = batch(10_000, 0);
        assertThrows(IllegalStateTransitionException.class, () -> draft.reverse("冲红", NOW, "JE-UNSETTLE-STL-1"));

        SettlementBatch confirmed = batch(10_000, 0);
        confirmed.confirm(NOW);
        assertThrows(IllegalStateTransitionException.class, () -> confirmed.reverse("冲红", NOW, "JE-UNSETTLE-STL-1"));
    }

    @Test
    @DisplayName("已出账批次冲红后进入 REVERSED 终态，并记下反向凭证、时间与原因")
    void reversesSettledBatch() {
        SettlementBatch batch = settled(10_000, 4_000);

        batch.reverse("  金额算错了  ", NOW.plusSeconds(60), "JE-UNSETTLE-STL-1");

        assertEquals(SettlementStatus.REVERSED, batch.status());
        assertEquals("金额算错了", batch.reversalReason(), "原因两端空白要 trim");
        assertEquals("JE-UNSETTLE-STL-1", batch.reversalEntryNo());
        assertEquals(NOW.plusSeconds(60), batch.reversedAt());
        assertEquals("JE-SETTLE-STL-1", batch.journalEntryNo(), "原结算凭证号保留：冲红不删历史");
        assertTrue(batch.status().isTerminal());
        assertFalse(SettlementStatus.SETTLED.canTransitionTo(SettlementStatus.VOID), "已出账仍然不能作废");
    }

    @Test
    @DisplayName("一张凭证只能冲一次：REVERSED 不能再冲红")
    void rejectsDoubleReversal() {
        SettlementBatch batch = settled(10_000, 0);
        batch.reverse("第一次", NOW, "JE-UNSETTLE-STL-1");

        assertThrows(IllegalStateTransitionException.class, () -> batch.reverse("第二次", NOW, "JE-UNSETTLE-STL-1-2"));
    }

    @Test
    @DisplayName("有结算凭证的批次冲红必须给出反向凭证号；没有凭证的批次冲红不得凭空造一张")
    void requiresReversalEntryOnlyWhenSettlementEntryExists() {
        SettlementBatch batch = settled(10_000, 0);
        assertThrows(IllegalArgumentException.class, () -> batch.reverse("冲红", NOW, null));
        assertThrows(IllegalArgumentException.class, () -> batch.reverse("冲红", NOW, " "));

        SettlementBatch zeroNet = settled(10_000, 10_000);
        assertNull(zeroNet.journalEntryNo(), "净额为零的出账没有凭证");
        assertThrows(IllegalArgumentException.class, () -> zeroNet.reverse("冲红", NOW, "JE-UNSETTLE-STL-1"));

        zeroNet.reverse("净额为零也要把这批数撤回", NOW, null);
        assertEquals(SettlementStatus.REVERSED, zeroNet.status());
        assertNull(zeroNet.reversalEntryNo());
    }

    @Test
    @DisplayName("冲红原因必填，且不超过 200 字")
    void validatesReversalReason() {
        SettlementBatch batch = settled(10_000, 0);
        assertThrows(IllegalArgumentException.class, () -> batch.reverse("  ", NOW, "JE-UNSETTLE-STL-1"));
        assertThrows(IllegalArgumentException.class, () -> batch.reverse("x".repeat(201), NOW, "JE-UNSETTLE-STL-1"));
    }

    private static SettlementBatch settled(long paidMinor, long refundedMinor) {
        SettlementBatch batch = batch(paidMinor, refundedMinor);
        batch.confirm(NOW);
        batch.settle(NOW, batch.netMinor() > 0 ? "JE-SETTLE-STL-1" : null);
        return batch;
    }

    private static SettlementBatch batch(long paidMinor, long refundedMinor) {
        return SettlementBatch.draft(
                "STL-1",
                "MRC-1",
                "CNY",
                LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 8),
                paidMinor,
                refundedMinor,
                2,
                NOW);
    }
}
