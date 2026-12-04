package io.github.rock.yichen.pay.core.payment;

import io.github.rock.yichen.pay.core.money.Money;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Currency;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RefundOrderTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final Instant NOW = Instant.parse("2026-12-04T00:00:00Z");

    @Test
    @DisplayName("新建退款单处于 CREATED")
    void createsInCreatedState() {
        RefundOrder refund = newRefund();

        assertEquals(RefundStatus.CREATED, refund.status());
        assertEquals("PO-1", refund.paymentOrderId());
    }

    @Test
    @DisplayName("正常退款流程：CREATED → PROCESSING → SUCCEEDED")
    void completesRefund() {
        RefundOrder refund = newRefund();

        refund.markProcessing(NOW);
        refund.markSucceeded("re_1", NOW);

        assertEquals(RefundStatus.SUCCEEDED, refund.status());
        assertEquals("re_1", refund.channelRefundNo());
        assertTrue(refund.status().isTerminal());
    }

    @Test
    @DisplayName("跳过 PROCESSING 直接成功会被拒绝，且不污染渠道退款号")
    void rejectsSkippingProcessing() {
        RefundOrder refund = newRefund();

        assertThrows(IllegalStateTransitionException.class,
                () -> refund.markSucceeded("re_1", NOW));

        assertEquals(RefundStatus.CREATED, refund.status());
        assertNull(refund.channelRefundNo());
    }

    @Test
    @DisplayName("退款金额必须大于 0")
    void rejectsZeroAmount() {
        assertThrows(IllegalArgumentException.class,
                () -> RefundOrder.create("RF-1", "PO-1", "IDEM-R1", Money.ofMinor(0, CNY), NOW));
    }

    @Test
    @DisplayName("终态不可再迁移")
    void terminalStateRejectsFurtherTransition() {
        RefundOrder refund = newRefund();
        refund.markProcessing(NOW);
        refund.markFailed("渠道拒绝", NOW);

        assertTrue(refund.status().isTerminal());
        assertThrows(IllegalStateTransitionException.class, () -> refund.markProcessing(NOW));
    }

    private RefundOrder newRefund() {
        return RefundOrder.create("RF-1", "PO-1", "IDEM-R1", Money.ofMinor(3_000, CNY), NOW);
    }
}
