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

    /**
     * 批量出单里的一户结果（ADR 0101）。
     *
     * @param status {@code CREATED}（本轮新建）/ {@code REUSED}（内容没变，返回既有那份）/
     *     {@code SKIPPED}（该月该币种没有结算资金）/ {@code FAILED}（单户失败，不影响其他户）
     */
    public record BatchItem(String merchantId, String status, String statementId, Long netMinor, String message) {}

    /** 批量出单结果：五个计数 + 逐户结论。整批不因某一家失败而失败。 */
    public record Batch(
            String month,
            String currency,
            int requested,
            int created,
            int reused,
            int skipped,
            int failed,
            List<BatchItem> items) {}

    /**
     * 出单覆盖的一行（ADR 0103）：一个商户在这个月该不该有单、实际有几份。
     *
     * <p>{@code status} 四态：{@code MISSING} 该出没出、{@code MULTI_VERSION} 有多个版本、
     * {@code EXTRA} 没有资金流却有单、{@code COVERED} 正好一份。异常在前——运营打开就该看到待办。</p>
     */
    public record CoverageRow(
            String merchantId,
            boolean expected,
            int statementCount,
            String latestStatementId,
            Long latestNetMinor,
            Instant latestGeneratedAt,
            String status) {}

    /** 覆盖概览：五个计数 + 行（异常优先），{@code truncated} 表示还有没列出来的商户。 */
    public record Coverage(
            String month,
            String currency,
            int expected,
            int covered,
            int missing,
            int multiVersion,
            int extra,
            boolean truncated,
            List<CoverageRow> rows) {}

    /** 一项数字在「快照」与「当期重算」之间的对照（ADR 0105）。 */
    public record DriftField(String field, long stored, long current) {}

    /** 五个数的一侧：快照侧或当期侧，字段同名便于逐项对照。 */
    public record DriftTotals(
            int settledCount,
            long settledMinor,
            int reversedCount,
            long reversedMinor,
            long netMinor,
            int eventCount) {}

    /**
     * 单据与当期口径的漂移（ADR 0105）。
     *
     * <p>{@code status} 三态：{@code MATCH} 完全一致、{@code DRIFT} 当期仍有事件但数字变了、
     * {@code GONE} 当期该商户该月该币种已没有任何事件（{@code current} 为 {@code null}）。
     * {@code fields} 只列不一致项，{@code MATCH} 时为空。漂移不是错误——快照按 ADR 0100 本就不动，
     * 这里只解释「差在哪、为什么」。</p>
     */
    public record Drift(
            String statementId,
            String merchantId,
            String month,
            String currency,
            String status,
            DriftTotals stored,
            DriftTotals current,
            List<DriftField> fields) {}

    /** 整月体检里的一份单据（ADR 0107）：只承载 {@code DRIFT} / {@code GONE}，{@code MATCH} 只计数。 */
    public record DriftScanRow(
            String statementId,
            String merchantId,
            String month,
            String currency,
            String status,
            DriftTotals stored,
            DriftTotals current,
            List<DriftField> fields) {}

    /**
     * 整月漂移体检结果（ADR 0107）：扫过几份、几份一致、几份变了、几份没了。
     *
     * <p>{@code rows} 只含不一致的（{@code GONE} 在前、{@code DRIFT} 在后），
     * {@code truncated=true} 表示当月单据数触到上限、还有没扫到的。</p>
     */
    public record DriftScan(
            String month,
            String currency,
            int scanned,
            int matched,
            int drifted,
            int gone,
            boolean truncated,
            List<DriftScanRow> rows) {}
}
