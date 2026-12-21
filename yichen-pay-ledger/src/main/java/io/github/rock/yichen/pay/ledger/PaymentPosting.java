package io.github.rock.yichen.pay.ledger;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.LedgerPort;
import java.time.Instant;
import java.util.List;

/**
 * 支付与退款的记账规则。凭证号由业务单号推导，天然幂等。
 */
public final class PaymentPosting {

    /** 凭证号前缀：支付凭证 {@code JE-PAY-<支付单号>}。查询端（巡检、控制台详情）必须引用同一常量。 */
    public static final String PAYMENT_ENTRY_PREFIX = "JE-PAY-";

    /** 凭证号前缀：退款凭证 {@code JE-REFUND-<退款单号>}。 */
    public static final String REFUND_ENTRY_PREFIX = "JE-REFUND-";

    public static LedgerPort.JournalEntry paymentSucceeded(String paymentOrderId, Money amount, Instant occurredAt) {
        return new LedgerPort.JournalEntry(
                PAYMENT_ENTRY_PREFIX + paymentOrderId,
                List.of(
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.CHANNEL_RECEIVABLE.code(), LedgerPort.Direction.DEBIT, amount),
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.MERCHANT_PAYABLE.code(), LedgerPort.Direction.CREDIT, amount)),
                occurredAt);
    }

    public static LedgerPort.JournalEntry refundSucceeded(String refundOrderId, Money amount, Instant occurredAt) {
        return new LedgerPort.JournalEntry(
                REFUND_ENTRY_PREFIX + refundOrderId,
                List.of(
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.MERCHANT_PAYABLE.code(), LedgerPort.Direction.DEBIT, amount),
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.CHANNEL_RECEIVABLE.code(), LedgerPort.Direction.CREDIT, amount)),
                occurredAt);
    }

    private PaymentPosting() {}
}
