package io.github.rock.yichen.pay.core.payment;

import io.github.rock.yichen.pay.core.money.Money;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Currency;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentOrderTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final Instant NOW = Instant.parse("2026-12-04T00:00:00Z");

    @Test
    @DisplayName("新建支付单处于 CREATED，已退款金额为 0")
    void createsInCreatedState() {
        PaymentOrder order = newOrder();

        assertEquals(PaymentStatus.CREATED, order.status());
        assertEquals(Money.ofMinor(0, CNY), order.refundedAmount());
        assertFalse(order.status().isTerminal());
    }

    @Test
    @DisplayName("正常支付流程：CREATED → PAYING → SUCCEEDED")
    void paysSuccessfully() {
        PaymentOrder order = newOrder();

        order.bindProvider("stripe");
        order.markPaying(NOW);
        order.markSucceeded("ch_123", NOW);

        assertEquals(PaymentStatus.SUCCEEDED, order.status());
        assertEquals("ch_123", order.channelTradeNo());
        assertEquals("stripe", order.provider());
    }

    @Test
    @DisplayName("跳过中间状态直接成功会被拒绝，且不污染渠道交易号")
    void rejectsSkippingStates() {
        PaymentOrder order = newOrder();

        assertThrows(IllegalStateTransitionException.class,
                () -> order.markSucceeded("ch_123", NOW));

        assertEquals(PaymentStatus.CREATED, order.status());
        assertNull(order.channelTradeNo());
    }

    @Test
    @DisplayName("终态不可再迁移")
    void terminalStateRejectsFurtherTransition() {
        PaymentOrder order = newOrder();

        order.markFailed("余额不足", NOW);

        assertTrue(order.status().isTerminal());
        assertEquals("余额不足", order.failureReason());
        assertThrows(IllegalStateTransitionException.class, () -> order.markPaying(NOW));
    }

    @Test
    @DisplayName("部分退款后再全额退款")
    void supportsPartialThenFullRefund() {
        PaymentOrder order = paidOrder();

        order.startRefund(NOW);
        order.applyRefund(Money.ofMinor(3_000, CNY), NOW);

        assertEquals(PaymentStatus.PARTIALLY_REFUNDED, order.status());
        assertEquals(Money.ofMinor(3_000, CNY), order.refundedAmount());

        order.startRefund(NOW);
        order.applyRefund(Money.ofMinor(7_000, CNY), NOW);

        assertEquals(PaymentStatus.REFUNDED, order.status());
        assertEquals(Money.ofMinor(10_000, CNY), order.refundedAmount());
    }

    @Test
    @DisplayName("退款总额超过支付金额会被拒绝")
    void rejectsRefundExceedingAmount() {
        PaymentOrder order = paidOrder();
        order.startRefund(NOW);

        assertThrows(IllegalArgumentException.class,
                () -> order.applyRefund(Money.ofMinor(10_001, CNY), NOW));
    }

    @Test
    @DisplayName("未支付成功的订单不能发起退款")
    void rejectsRefundBeforeSuccess() {
        PaymentOrder order = newOrder();

        assertThrows(IllegalStateTransitionException.class, () -> order.startRefund(NOW));
    }

    private PaymentOrder newOrder() {
        return PaymentOrder.create("PO-1", "M-1", "IDEM-1", Money.ofMinor(10_000, CNY), NOW);
    }

    private PaymentOrder paidOrder() {
        PaymentOrder order = newOrder();
        order.markPaying(NOW);
        order.markSucceeded("ch_123", NOW);
        return order;
    }
}
