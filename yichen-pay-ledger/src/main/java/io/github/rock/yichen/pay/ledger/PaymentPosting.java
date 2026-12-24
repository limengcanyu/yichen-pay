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

    /**
     * 凭证号前缀：人工补账凭证 {@code JE-MANUAL-<单号>}（ADR 0123）。
     *
     * <p>与两条自动链分开前缀，是为了事后能一眼看出这张凭证是人补的还是渠道回调写的——
     * 对账、审计与追责都要这个区分。</p>
     */
    public static final String MANUAL_ENTRY_PREFIX = "JE-MANUAL-";

    /**
     * 凭证号前缀：冲销凭证 {@code JE-REVERSAL-<原凭证号>}（ADR 0124）。
     *
     * <p>红冲不删原凭证、不改原凭证，只追加一张方向相反的凭证。套一层前缀的好处是「这张是否已被
     * 红冲」可以靠 {@code exists(前缀 + 原凭证号)} 判断，不需要给 {@code journal_entry} 加列。</p>
     */
    public static final String REVERSAL_ENTRY_PREFIX = "JE-REVERSAL-";

    /**
     * 同一张单人工补账多次时的序号分隔符：{@code JE-MANUAL-<单号>#2}（ADR 0128）。
     *
     * <p>用 {@code #} 而不是 {@code -}：业务单号本身含 {@code -}（{@code PO-20261224-0001}），
     * 用 {@code -} 会让 {@code JE-MANUAL-PO-1-2} 与 {@code JE-MANUAL-PO-1} 的前缀族边界产生歧义。
     * 第一张不带序号，保持与存量凭证一致。</p>
     */
    public static final String MANUAL_ENTRY_SEQUENCE_SEPARATOR = "#";

    public static LedgerPort.JournalEntry paymentSucceeded(String paymentOrderId, Money amount, Instant occurredAt) {
        return new LedgerPort.JournalEntry(
                PAYMENT_ENTRY_PREFIX + paymentOrderId,
                paymentOrderId,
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
                refundOrderId,
                List.of(
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.MERCHANT_PAYABLE.code(), LedgerPort.Direction.DEBIT, amount),
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.CHANNEL_RECEIVABLE.code(), LedgerPort.Direction.CREDIT, amount)),
                occurredAt);
    }

    /**
     * 线下已结的支付单补账（ADR 0123）：与 {@link #paymentSucceeded} 同一笔经济事实、同一套科目与方向，
     * 只是触发方式从「渠道回调」换成「人的判断」。金额必须照抄单据，调用方不做二次加工。
     */
    public static LedgerPort.JournalEntry manualSettledPayment(
            String paymentOrderId, Money amount, Instant occurredAt) {
        return manualSettledPayment(paymentOrderId, amount, occurredAt, 1);
    }

    /**
     * 第 {@code sequence} 次为同一张支付单补账（ADR 0128）：第一张沿用无后缀凭证号，
     * 红冲之后的重新补账从 {@code #2} 起。序号由调用方在业务单行锁内推导。
     */
    public static LedgerPort.JournalEntry manualSettledPayment(
            String paymentOrderId, Money amount, Instant occurredAt, int sequence) {
        return new LedgerPort.JournalEntry(
                manualEntryNo(paymentOrderId, sequence),
                paymentOrderId,
                List.of(
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.CHANNEL_RECEIVABLE.code(), LedgerPort.Direction.DEBIT, amount),
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.MERCHANT_PAYABLE.code(), LedgerPort.Direction.CREDIT, amount)),
                occurredAt);
    }

    /** 线下已结的退款单补账（ADR 0123）：方向与 {@link #refundSucceeded} 一致。 */
    public static LedgerPort.JournalEntry manualSettledRefund(String refundOrderId, Money amount, Instant occurredAt) {
        return manualSettledRefund(refundOrderId, amount, occurredAt, 1);
    }

    /** 第 {@code sequence} 次为同一张退款单补账（ADR 0128），规则同 {@link #manualSettledPayment}。 */
    public static LedgerPort.JournalEntry manualSettledRefund(
            String refundOrderId, Money amount, Instant occurredAt, int sequence) {
        return new LedgerPort.JournalEntry(
                manualEntryNo(refundOrderId, sequence),
                refundOrderId,
                List.of(
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.MERCHANT_PAYABLE.code(), LedgerPort.Direction.DEBIT, amount),
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.CHANNEL_RECEIVABLE.code(), LedgerPort.Direction.CREDIT, amount)),
                occurredAt);
    }

    /**
     * 红冲一张凭证（ADR 0124）：分录条数、科目、金额照抄，{@code DEBIT} 与 {@code CREDIT} 互换。
     *
     * <p>互换后两边总额仍然相等，所以借贷平衡是构造上保证的（{@link LedgerPort.JournalEntry} 会再校验一次）。
     * 金额与科目都由原凭证决定，调用方不能传——红冲能决定的只有「撤不撤」。</p>
     */
    public static LedgerPort.JournalEntry reversal(LedgerPort.JournalEntry original, Instant occurredAt) {
        List<LedgerPort.LedgerLine> flipped = original.lines().stream()
                .map(line -> new LedgerPort.LedgerLine(
                        line.accountCode(),
                        line.direction() == LedgerPort.Direction.DEBIT
                                ? LedgerPort.Direction.CREDIT
                                : LedgerPort.Direction.DEBIT,
                        line.amount()))
                .toList();
        // subject_no 照抄原凭证（ADR 0128）：按单号取家族时红冲天然在内，净额口径不必再 join
        return new LedgerPort.JournalEntry(
                REVERSAL_ENTRY_PREFIX + original.entryNo(), original.subjectNo(), flipped, occurredAt);
    }

    /** 人工补账凭证号：{@code sequence <= 1} 用第一张的形态，其余追加 {@code #n}。 */
    public static String manualEntryNo(String targetId, int sequence) {
        if (sequence <= 1) {
            return MANUAL_ENTRY_PREFIX + targetId;
        }
        return MANUAL_ENTRY_PREFIX + targetId + MANUAL_ENTRY_SEQUENCE_SEPARATOR + sequence;
    }

    /**
     * 从人工补账凭证号读出序号；不是 {@code JE-MANUAL-} 家族的返回 0（哨兵：不参与序号推导）。
     *
     * <p>必须按数字解析而不是字符串排序：{@code #10} 按字符串排在 {@code #9} 之前。</p>
     */
    public static int manualEntrySequence(String entryNo) {
        if (entryNo == null || !entryNo.startsWith(MANUAL_ENTRY_PREFIX)) {
            return 0;
        }
        int at = entryNo.lastIndexOf(MANUAL_ENTRY_SEQUENCE_SEPARATOR);
        if (at < 0) {
            return 1;
        }
        try {
            return Integer.parseInt(entryNo.substring(at + 1));
        } catch (NumberFormatException ex) {
            // 单号里自带 # 不是我们的格式，按第一张处理（宁可判成已存在，也不静默覆盖）
            return 1;
        }
    }

    /** 这张凭证是否是红冲凭证（红冲的指向由凭证号前缀表达，ADR 0128 决策 5）。 */
    public static boolean isReversal(String entryNo) {
        return entryNo != null && entryNo.startsWith(REVERSAL_ENTRY_PREFIX);
    }

    private PaymentPosting() {}
}
