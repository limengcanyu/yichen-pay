package io.github.rock.yichen.pay.ledger;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.LedgerPort;

import java.time.Instant;
import java.util.List;

/**
 * 支付与退款的记账规则。凭证号由业务单号推导，天然幂等。
 */
public final class PaymentPosting {

    public static LedgerPort.JournalEntry paymentSucceeded(String paymentOrderId, Money amount, Instant occurredAt) {
        return new LedgerPort.JournalEntry(
                "JE-PAY-" + paymentOrderId,
                List.of(
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.CHANNEL_RECEIVABLE.code(), LedgerPort.Direction.DEBIT, amount),
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.MERCHANT_PAYABLE.code(), LedgerPort.Direction.CREDIT, amount)),
                occurredAt);
    }

    public static LedgerPort.JournalEntry refundSucceeded(String refundOrderId, Money amount, Instant occurredAt) {
        return new LedgerPort.JournalEntry(
                "JE-REFUND-" + refundOrderId,
                List.of(
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.MERCHANT_PAYABLE.code(), LedgerPort.Direction.DEBIT, amount),
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.CHANNEL_RECEIVABLE.code(), LedgerPort.Direction.CREDIT, amount)),
                occurredAt);
    }

    private PaymentPosting() {
    }
}
