package io.github.rock.yichen.pay.app.reconciliation;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * 日终对账用例入口。对账以业务日 + 渠道为唯一维度，重复触发返回同一批次。
 */
public interface ReconciliationService {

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
    ReconTicket resolveTicket(String ticketId, String remark);

    /** 删除已有批次并对同一业务日重新对账，用于补录流水或修正数据后复算。 */
    BatchSummary rerunBatch(String batchId);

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
            Instant updatedAt) {}

    record BatchDetail(BatchSummary batch, List<ReconItem> items, List<ReconTicket> tickets) {}
}
