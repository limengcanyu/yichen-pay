package io.github.rock.yichen.pay.ledger;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.LedgerPort;
import java.time.Instant;
import java.util.List;

/**
 * 结算出账的记账规则（ADR 0093）。
 *
 * <p>商户的钱一直在「渠道应收」里，出账就是把它从渠道账户划到商户的银行账户：
 * <b>借 {@code 2201} 商户待结算（负债减少）、贷 {@code 1101} 渠道应收（资产减少）</b>。
 * 不新增「银行存款」科目——本项目账上从不持有这笔现金，钱在渠道账户里，1101 就是它的资产科目。</p>
 *
 * <p>凭证号 {@code JE-SETTLE-<批次号>} 由批次号推导，与支付/退款同一幂等思路。</p>
 *
 * <p>冲红（ADR 0095）是它的镜像：<b>借 {@code 1101} 渠道应收、贷 {@code 2201} 商户待结算</b>，
 * 把负债与资产都加回来。冲红用独立前缀 {@code JE-UNSETTLE-<批次号>}——它不能被结算链的前缀约定
 * 「{@code JE-SETTLE-} 后紧跟批次号」吞掉，否则查询端会剥出 {@code RV-<批次号>} 这种对不上的单号。</p>
 *
 * <p>{@code subject_no} 写批次号（ADR 0132）：结算批次也算「凭证归属的单据」，与支付单、退款单同列。
 * 类型仍由凭证号前缀判断，不加 {@code subject_type}。</p>
 */
public final class SettlementPosting {

    /** 凭证号前缀：结算凭证 {@code JE-SETTLE-<结算批次号>}。查询端（商户净额、巡检）必须引用同一常量。 */
    public static final String PAYOUT_ENTRY_PREFIX = "JE-SETTLE-";

    /** 冲红凭证前缀：{@code JE-UNSETTLE-<结算批次号>}。与出账前缀分开，查询端才能各自剥出批次号。 */
    public static final String REVERSAL_ENTRY_PREFIX = "JE-UNSETTLE-";

    public static LedgerPort.JournalEntry settled(String settlementBatchId, Money amount, Instant occurredAt) {
        if (amount == null || amount.minorUnits() <= 0) {
            throw new IllegalArgumentException("结算金额必须大于 0");
        }
        return new LedgerPort.JournalEntry(
                entryNo(settlementBatchId),
                settlementBatchId,
                List.of(
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.MERCHANT_PAYABLE.code(), LedgerPort.Direction.DEBIT, amount),
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.CHANNEL_RECEIVABLE.code(), LedgerPort.Direction.CREDIT, amount)),
                occurredAt);
    }

    /** 冲红凭证：出账的镜像分录，金额取原结算凭证的金额（ADR 0095 决策 2）。 */
    public static LedgerPort.JournalEntry reversed(String settlementBatchId, Money amount, Instant occurredAt) {
        if (amount == null || amount.minorUnits() <= 0) {
            throw new IllegalArgumentException("冲红金额必须大于 0");
        }
        return new LedgerPort.JournalEntry(
                reversalEntryNo(settlementBatchId),
                settlementBatchId,
                List.of(
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.CHANNEL_RECEIVABLE.code(), LedgerPort.Direction.DEBIT, amount),
                        new LedgerPort.LedgerLine(
                                ChartOfAccounts.MERCHANT_PAYABLE.code(), LedgerPort.Direction.CREDIT, amount)),
                occurredAt);
    }

    /** 批次号到冲红凭证号的映射。 */
    public static String reversalEntryNo(String settlementBatchId) {
        if (settlementBatchId == null || settlementBatchId.isBlank()) {
            throw new IllegalArgumentException("结算批次号不能为空");
        }
        return REVERSAL_ENTRY_PREFIX + settlementBatchId;
    }

    /** 批次号到凭证号的唯一映射；唯一索引建在凭证号上，所以同批次不可能记两遍。 */
    public static String entryNo(String settlementBatchId) {
        if (settlementBatchId == null || settlementBatchId.isBlank()) {
            throw new IllegalArgumentException("结算批次号不能为空");
        }
        return PAYOUT_ENTRY_PREFIX + settlementBatchId;
    }

    private SettlementPosting() {}
}
