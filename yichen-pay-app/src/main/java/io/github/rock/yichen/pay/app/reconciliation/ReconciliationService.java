package io.github.rock.yichen.pay.app.reconciliation;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * 日终对账用例入口。对账以业务日 + 渠道为唯一维度，重复触发返回同一批次。
 */
public interface ReconciliationService {

    /**
     * 工单处理说明上限（ADR 0192）：开放 API 与控制器两个入口共用这一个数字。
     *
     * <p>列宽是 512，业务上限收紧到 200——两个入口若各写一份，就会重演「同一业务动作两种结局」。
     */
    int REMARK_MAX_LENGTH = 200;

    /** 对指定业务日执行对账，返回批次摘要。 */
    BatchSummary reconcile(LocalDate bizDate);

    /** 查询批次明细与差错工单。 */
    BatchDetail queryBatch(String batchId);

    /**
     * 按商户查询批次明细。merchantId 为空表示平台视角；商户视角下批次汇总按该商户明细重算，
     * 批次不含该商户明细时按不存在处理。
     */
    BatchDetail queryBatch(String batchId, String merchantId);

    /** 处理差错工单，幂等：已处理的不再变更。 */
    ReconTicket resolveTicket(String ticketId, String remark, String operator);

    /** 开放 API 没有用户身份，统一记为 {@code api}（ADR 0081）。 */
    default ReconTicket resolveTicket(String ticketId, String remark) {
        return resolveTicket(ticketId, remark, "api");
    }

    /**
     * 批量处理差错工单（ADR 0073）：逐条独立、部分成功，不做整体事务。
     *
     * <p>已处理计入 {@code skipped}（幂等，不是失败），不存在的 id 计入 {@code missing}；
     * 返回 id 列表而不是计数，调用方要按结果勾掉成功的。
     */
    BatchResolveResult resolveTickets(List<String> ticketIds, String remark, String operator);

    default BatchResolveResult resolveTickets(List<String> ticketIds, String remark) {
        return resolveTickets(ticketIds, remark, "api");
    }

    /** 批量处理结果：本次真正处理的、幂等跳过的、找不到的，各自给出 id。 */
    record BatchResolveResult(List<String> resolved, List<String> skipped, List<String> missing) {}

    /**
     * 删除已有批次并对同一业务日重新对账，用于补录流水或修正数据后复算。
     *
     * <p>返回新批次与「重跑前后差异对比」（ADR 0079）：闭合多少、新开多少、类型变化多少、还剩多少没变。
     * 每次重跑都会写一条只增不改的 `recon_rerun_log`（ADR 0080）。
     */
    RerunResult rerunBatch(String batchId, String operator);

    /** 开放 API 没有用户身份，统一记为 {@code api}。 */
    default RerunResult rerunBatch(String batchId) {
        return rerunBatch(batchId, "api");
    }

    /** 按业务日查重跑历史，倒序；只看计数，明细看当时的批次（ADR 0080）。 */
    List<RerunLog> rerunLogs(LocalDate bizDate, int limit);

    /** 一次重跑的留痕：两个批次号都是历史值，可能已被后续重跑删除。 */
    record RerunLog(
            long id,
            String previousBatchId,
            String newBatchId,
            LocalDate bizDate,
            String provider,
            int previousDiffCount,
            int diffCount,
            int closedCount,
            int openedCount,
            int changedCount,
            int unchangedCount,
            boolean truncated,
            String operator,
            Instant createdAt) {}

    /** 重跑结果：新批次 + 与旧批次的差异对比。 */
    record RerunResult(BatchSummary batch, RerunComparison comparison) {}

    /**
     * 重跑前后的差异对比。两条恒等式必须成立（ADR 0079）：
     * {@code closed + changed + unchangedCount = previousDiffCount}、
     * {@code opened + changed + unchangedCount = diffCount}。
     *
     * @param closed 旧有差异、新批次已对平或该项不再存在
     * @param opened 新批次有差异、旧批次没有差异或没有该项
     * @param changed 两批次都是差异但类型变了
     * @param unchangedCount 两批次都是差异且类型相同（只给计数）
     * @param truncated 任一明细组被截断（每组上限 200 条，计数仍是真实值）
     */
    record RerunComparison(
            String previousBatchId,
            LocalDate bizDate,
            int previousDiffCount,
            int diffCount,
            int unchangedCount,
            List<DiffChange> closed,
            List<DiffChange> opened,
            List<DiffChange> changed,
            boolean truncated) {}

    /** 单条差异在两批次之间的变化；{@code fromDiffType} 为 null 表示旧批次没有该项。 */
    record DiffChange(String kind, String bizNo, String fromDiffType, String toDiffType) {}

    record BatchSummary(
            String id,
            LocalDate bizDate,
            String provider,
            String status,
            int totalCount,
            int matchedCount,
            int diffCount,
            Instant createdAt,
            Instant completedAt) {}

    /** merchantId 为空表示无主流水（渠道独有且无法匹配本地单），归平台视角。 */
    record ReconItem(
            long id,
            String kind,
            String bizNo,
            String merchantId,
            Long localAmountMinor,
            Long channelAmountMinor,
            String localStatus,
            String channelStatus,
            String currency,
            String diffType) {}

    record ReconTicket(
            String id,
            String batchId,
            long reconItemId,
            String diffType,
            String status,
            String remark,
            Instant createdAt,
            Instant updatedAt,
            String resolvedBy,
            Instant resolvedAt) {}

    record BatchDetail(BatchSummary batch, List<ReconItem> items, List<ReconTicket> tickets) {}
}
