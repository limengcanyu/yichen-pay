package io.github.rock.yichen.pay.app.settlement;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * 月度对账单快照（ADR 0100）：发给商户的那份"这个月结了多少"。
 *
 * <p>一张单据 = 商户 + 币种 + 月份。生成时把月报的汇总与事件流整份复制进来，之后只增不改：
 * 某批事后被冲红，旧单据不会跟着变——财务拿去做账的那份数必须一直对得上。</p>
 *
 * <p>{@code batchStatus} / 凭证号都是快照而非引用，文件必须能自己说明"这条是出账还是冲红、
 * 对应哪张凭证"。商户名不进快照，归属以 {@code merchantId} 为准（同 ADR 0096）。</p>
 */
public record SettlementMonthStatement(
        String id,
        String merchantId,
        String currency,
        String month,
        LocalDate monthStart,
        LocalDate monthEndExclusive,
        int settledCount,
        long settledMinor,
        int reversedCount,
        long reversedMinor,
        long netMinor,
        int eventCount,
        Instant generatedAt,
        String generatedBy) {

    /** 一行事件：一条出账或冲红，金额恒为正，方向由 {@code direction} 表达。 */
    public record Item(
            int lineNo,
            String direction,
            String batchId,
            String batchStatus,
            String currency,
            LocalDate periodStart,
            LocalDate periodEnd,
            long netMinor,
            String journalEntryNo,
            String reversalEntryNo,
            Instant occurredAt) {}

    /** 单据本体 + 事件行。 */
    public record Detail(SettlementMonthStatement statement, List<Item> items) {}
}
