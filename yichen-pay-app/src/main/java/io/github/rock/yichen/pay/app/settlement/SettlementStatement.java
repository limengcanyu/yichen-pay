package io.github.rock.yichen.pay.app.settlement;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * 结算对账单快照（ADR 0096）。
 *
 * <p>生成时把批次头与明细整份复制下来，之后只增不改：批次后来被冲红、同区间重新生成，都不会改动已发出的对账单。
 * 这是刻意的——发给商户的那份数必须始终对应「当时发出去的样子」，否则核对变成追着数据跑。</p>
 *
 * <p>{@code batchStatus} / {@code journalEntryNo} / {@code reversalEntryNo} 是快照而非引用：
 * 文件必须能自己说明「这份是出账那份还是冲红那份」。商户名不进快照，归属以 {@code merchantId} 为准。</p>
 */
public record SettlementStatement(
        String id,
        String batchId,
        String merchantId,
        String currency,
        LocalDate periodStart,
        LocalDate periodEnd,
        long paidMinor,
        long refundedMinor,
        long netMinor,
        int itemCount,
        String batchStatus,
        String journalEntryNo,
        String reversalEntryNo,
        Instant generatedAt,
        String generatedBy) {

    /** 一行明细：一条账本凭证，金额恒为正，方向由 {@code kind} 表达。 */
    public record Item(
            int lineNo, String entryNo, String kind, long amountMinor, String currency, Instant occurredAt) {}

    /** 对账单本体 + 明细。 */
    public record Detail(SettlementStatement statement, List<Item> items) {}
}
