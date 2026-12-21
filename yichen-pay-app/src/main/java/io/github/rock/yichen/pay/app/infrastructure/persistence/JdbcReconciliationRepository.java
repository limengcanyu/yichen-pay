package io.github.rock.yichen.pay.app.infrastructure.persistence;

import io.github.rock.yichen.pay.app.reconciliation.ReconciliationService;
import io.github.rock.yichen.pay.core.port.ChannelStatementPort;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 对账数据访问：读取本地成功流水，持久化批次、明细与差错工单。
 */
@Repository
public class JdbcReconciliationRepository {

    private final JdbcClient jdbc;

    public JdbcReconciliationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<LocalRecord> loadLocalRecords(Instant fromInclusive, Instant toExclusive) {
        List<LocalRecord> records = new ArrayList<>();
        records.addAll(jdbc.sql(
                        """
                        SELECT channel_trade_no AS biz_no, merchant_id, amount_minor, currency, status
                        FROM payment_order
                        WHERE created_at >= :fromInclusive AND created_at < :toExclusive
                          AND channel_trade_no IS NOT NULL
                          AND status IN ('SUCCEEDED', 'PARTIALLY_REFUNDED', 'REFUNDED')
                        """)
                .param("fromInclusive", Timestamp.from(fromInclusive))
                .param("toExclusive", Timestamp.from(toExclusive))
                .query((rs, rowNum) -> new LocalRecord(
                        ChannelStatementPort.Kind.PAYMENT,
                        rs.getString("biz_no"),
                        rs.getString("merchant_id"),
                        rs.getLong("amount_minor"),
                        rs.getString("currency"),
                        rs.getString("status")))
                .list());
        records.addAll(jdbc.sql(
                        """
                        SELECT ro.channel_refund_no AS biz_no, po.merchant_id, ro.amount_minor,
                               ro.currency, ro.status
                        FROM refund_order ro
                        JOIN payment_order po ON po.id = ro.payment_order_id
                        WHERE ro.created_at >= :fromInclusive AND ro.created_at < :toExclusive
                          AND ro.channel_refund_no IS NOT NULL
                          AND ro.status = 'SUCCEEDED'
                        """)
                .param("fromInclusive", Timestamp.from(fromInclusive))
                .param("toExclusive", Timestamp.from(toExclusive))
                .query((rs, rowNum) -> new LocalRecord(
                        ChannelStatementPort.Kind.REFUND,
                        rs.getString("biz_no"),
                        rs.getString("merchant_id"),
                        rs.getLong("amount_minor"),
                        rs.getString("currency"),
                        rs.getString("status")))
                .list());
        return records;
    }

    public Optional<ReconciliationService.BatchSummary> findBatch(LocalDate bizDate, String provider) {
        return jdbc.sql(
                        """
                        SELECT id, biz_date, provider, status, total_count, matched_count, diff_count,
                               created_at, completed_at
                        FROM recon_batch
                        WHERE biz_date = :bizDate AND provider = :provider
                        """)
                .param("bizDate", Date.valueOf(bizDate))
                .param("provider", provider)
                .query((rs, rowNum) -> mapBatch(rs))
                .optional();
    }

    public Optional<ReconciliationService.BatchSummary> findBatchById(String batchId) {
        return jdbc.sql(
                        """
                        SELECT id, biz_date, provider, status, total_count, matched_count, diff_count,
                               created_at, completed_at
                        FROM recon_batch
                        WHERE id = :id
                        """)
                .param("id", batchId)
                .query((rs, rowNum) -> mapBatch(rs))
                .optional();
    }

    /** 批次以 (biz_date, provider) 唯一，冲突时返回 false。 */
    public boolean insertBatch(ReconciliationService.BatchSummary batch) {
        int rows = jdbc.sql(
                        """
                        INSERT INTO recon_batch (
                            id, biz_date, provider, status, total_count, matched_count, diff_count,
                            created_at, completed_at)
                        VALUES (
                            :id, :bizDate, :provider, :status, :totalCount, :matchedCount, :diffCount,
                            :createdAt, :completedAt)
                        ON CONFLICT (biz_date, provider) DO NOTHING
                        """)
                .param("id", batch.id())
                .param("bizDate", Date.valueOf(batch.bizDate()))
                .param("provider", batch.provider())
                .param("status", batch.status())
                .param("totalCount", batch.totalCount())
                .param("matchedCount", batch.matchedCount())
                .param("diffCount", batch.diffCount())
                .param("createdAt", Timestamp.from(batch.createdAt()))
                .param("completedAt", batch.completedAt() == null ? null : Timestamp.from(batch.completedAt()))
                .update();
        return rows > 0;
    }

    /** 插入对账明细，返回自增主键。 */
    public long insertItem(String batchId, ReconciliationService.ReconItem item, Instant now) {
        return jdbc.sql(
                        """
                        INSERT INTO recon_item (
                            batch_id, kind, biz_no, merchant_id, local_amount_minor, channel_amount_minor,
                            local_status, channel_status, currency, diff_type, created_at)
                        VALUES (
                            :batchId, :kind, :bizNo, :merchantId, :localAmountMinor, :channelAmountMinor,
                            :localStatus, :channelStatus, :currency, :diffType, :createdAt)
                        RETURNING id
                        """)
                .param("batchId", batchId)
                .param("kind", item.kind())
                .param("bizNo", item.bizNo())
                .param("merchantId", item.merchantId())
                .param("localAmountMinor", item.localAmountMinor())
                .param("channelAmountMinor", item.channelAmountMinor())
                .param("localStatus", item.localStatus())
                .param("channelStatus", item.channelStatus())
                .param("currency", item.currency())
                .param("diffType", item.diffType())
                .param("createdAt", Timestamp.from(now))
                .query(Long.class)
                .single();
    }

    public void insertTicket(ReconciliationService.ReconTicket ticket) {
        jdbc.sql(
                        """
                        INSERT INTO recon_diff_ticket (
                            id, batch_id, recon_item_id, diff_type, status, remark, created_at, updated_at,
                            resolved_by, resolved_at)
                        VALUES (
                            :id, :batchId, :reconItemId, :diffType, :status, :remark, :createdAt, :updatedAt,
                            :resolvedBy, :resolvedAt)
                        """)
                .param("id", ticket.id())
                .param("batchId", ticket.batchId())
                .param("reconItemId", ticket.reconItemId())
                .param("diffType", ticket.diffType())
                .param("status", ticket.status())
                .param("remark", ticket.remark())
                .param("createdAt", Timestamp.from(ticket.createdAt()))
                .param("updatedAt", Timestamp.from(ticket.updatedAt()))
                .param("resolvedBy", ticket.resolvedBy())
                .param("resolvedAt", ticket.resolvedAt() == null ? null : Timestamp.from(ticket.resolvedAt()))
                .update();
    }

    /** 重跑留痕：只存计数，两个批次号是历史值（无外键，ADR 0080）。 */
    public void insertRerunLog(
            ReconciliationService.BatchSummary previous,
            ReconciliationService.BatchSummary current,
            ReconciliationService.RerunComparison comparison,
            String operator,
            Instant createdAt) {
        jdbc.sql(
                        """
                        INSERT INTO recon_rerun_log (previous_batch_id, new_batch_id, biz_date, provider,
                                                     previous_diff_count, diff_count, closed_count, opened_count,
                                                     changed_count, unchanged_count, truncated, operator, created_at)
                        VALUES (:previousBatchId, :newBatchId, :bizDate, :provider,
                                :previousDiffCount, :diffCount, :closedCount, :openedCount,
                                :changedCount, :unchangedCount, :truncated, :operator, :createdAt)
                        """)
                .param("previousBatchId", previous.id())
                .param("newBatchId", current.id())
                .param("bizDate", Date.valueOf(current.bizDate()))
                .param("provider", current.provider())
                .param("previousDiffCount", comparison.previousDiffCount())
                .param("diffCount", comparison.diffCount())
                .param("closedCount", comparison.closed().size())
                .param("openedCount", comparison.opened().size())
                .param("changedCount", comparison.changed().size())
                .param("unchangedCount", comparison.unchangedCount())
                .param("truncated", comparison.truncated())
                .param("operator", operator == null || operator.isBlank() ? "unknown" : operator)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }

    public List<ReconciliationService.RerunLog> findRerunLogs(LocalDate bizDate, int limit) {
        return jdbc.sql(
                        """
                        SELECT id, previous_batch_id, new_batch_id, biz_date, provider,
                               previous_diff_count, diff_count, closed_count, opened_count,
                               changed_count, unchanged_count, truncated, operator, created_at
                        FROM recon_rerun_log
                        WHERE biz_date = :bizDate
                        ORDER BY created_at DESC, id DESC
                        LIMIT :limit
                        """)
                .param("bizDate", Date.valueOf(bizDate))
                .param("limit", limit)
                .query((rs, rowNum) -> new ReconciliationService.RerunLog(
                        rs.getLong("id"),
                        rs.getString("previous_batch_id"),
                        rs.getString("new_batch_id"),
                        rs.getObject("biz_date", LocalDate.class),
                        rs.getString("provider"),
                        rs.getInt("previous_diff_count"),
                        rs.getInt("diff_count"),
                        rs.getInt("closed_count"),
                        rs.getInt("opened_count"),
                        rs.getInt("changed_count"),
                        rs.getInt("unchanged_count"),
                        rs.getBoolean("truncated"),
                        rs.getString("operator"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    public List<ReconciliationService.ReconItem> findItems(String batchId, String merchantId) {
        String sql =
                """
                SELECT id, kind, biz_no, merchant_id, local_amount_minor, channel_amount_minor,
                       local_status, channel_status, currency, diff_type
                FROM recon_item
                WHERE batch_id = :batchId"""
                        + (merchantId == null ? "" : " AND merchant_id = :merchantId")
                        + " ORDER BY kind, biz_no";
        var spec = jdbc.sql(sql).param("batchId", batchId);
        if (merchantId != null) {
            spec = spec.param("merchantId", merchantId);
        }
        return spec.query((rs, rowNum) -> new ReconciliationService.ReconItem(
                        rs.getLong("id"),
                        rs.getString("kind"),
                        rs.getString("biz_no"),
                        rs.getString("merchant_id"),
                        rs.getObject("local_amount_minor", Long.class),
                        rs.getObject("channel_amount_minor", Long.class),
                        rs.getString("local_status"),
                        rs.getString("channel_status"),
                        rs.getString("currency"),
                        rs.getString("diff_type")))
                .list();
    }

    public List<ReconciliationService.ReconTicket> findTickets(String batchId, String merchantId) {
        String sql =
                """
                SELECT t.id, t.batch_id, t.recon_item_id, t.diff_type, t.status, t.remark,
                       t.created_at, t.updated_at, t.resolved_by, t.resolved_at
                FROM recon_diff_ticket t
                JOIN recon_item i ON i.id = t.recon_item_id
                WHERE t.batch_id = :batchId"""
                        + (merchantId == null ? "" : " AND i.merchant_id = :merchantId")
                        + " ORDER BY t.id";
        var spec = jdbc.sql(sql).param("batchId", batchId);
        if (merchantId != null) {
            spec = spec.param("merchantId", merchantId);
        }
        return spec.query((rs, rowNum) -> mapTicket(rs)).list();
    }

    /**
     * 按 id 批量取工单（ADR 0073）：一条 {@code IN} 查询顶替 200 次单查；入参为空时直接返回空列表，
     * 不让 SQL 拼出 {@code IN ()} 这种非法语法。
     */
    public List<ReconciliationService.ReconTicket> findTicketsByIds(List<String> ticketIds) {
        if (ticketIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(
                        """
                        SELECT id, batch_id, recon_item_id, diff_type, status, remark, created_at, updated_at,
                               resolved_by, resolved_at
                        FROM recon_diff_ticket
                        WHERE id IN (:ticketIds)
                        """)
                .param("ticketIds", ticketIds)
                .query((rs, rowNum) -> mapTicket(rs))
                .list();
    }

    public Optional<ReconciliationService.ReconTicket> findTicket(String ticketId) {
        return jdbc.sql(
                        """
                        SELECT id, batch_id, recon_item_id, diff_type, status, remark, created_at, updated_at,
                               resolved_by, resolved_at
                        FROM recon_diff_ticket
                        WHERE id = :id
                        """)
                .param("id", ticketId)
                .query((rs, rowNum) -> mapTicket(rs))
                .optional();
    }

    /** 处置留痕（ADR 0081）：只在这一条 OPEN → RESOLVED 上写，重复处理不会改写人和时间。 */
    public void resolveTicket(String ticketId, String remark, String operator, Instant now) {
        jdbc.sql(
                        """
                        UPDATE recon_diff_ticket
                        SET status = 'RESOLVED', remark = :remark, updated_at = :updatedAt,
                            resolved_by = :resolvedBy, resolved_at = :resolvedAt
                        WHERE id = :id AND status = 'OPEN'
                        """)
                .param("id", ticketId)
                .param("remark", remark)
                .param("resolvedBy", operator == null || operator.isBlank() ? null : operator)
                .param("resolvedAt", Timestamp.from(now))
                .param("updatedAt", Timestamp.from(now))
                .update();
    }

    /** 重跑批次前清理：按 tickets → items → batch 顺序删除（外键无级联）。 */
    public void deleteTicketsByBatch(String batchId) {
        jdbc.sql("DELETE FROM recon_diff_ticket WHERE batch_id = :batchId")
                .param("batchId", batchId)
                .update();
    }

    public void deleteItemsByBatch(String batchId) {
        jdbc.sql("DELETE FROM recon_item WHERE batch_id = :batchId")
                .param("batchId", batchId)
                .update();
    }

    public boolean deleteBatch(String batchId) {
        return jdbc.sql("DELETE FROM recon_batch WHERE id = :batchId")
                        .param("batchId", batchId)
                        .update()
                > 0;
    }

    private ReconciliationService.BatchSummary mapBatch(ResultSet rs) throws SQLException {
        Timestamp completedAt = rs.getTimestamp("completed_at");
        return new ReconciliationService.BatchSummary(
                rs.getString("id"),
                rs.getDate("biz_date").toLocalDate(),
                rs.getString("provider"),
                rs.getString("status"),
                rs.getInt("total_count"),
                rs.getInt("matched_count"),
                rs.getInt("diff_count"),
                rs.getTimestamp("created_at").toInstant(),
                completedAt == null ? null : completedAt.toInstant());
    }

    private ReconciliationService.ReconTicket mapTicket(ResultSet rs) throws SQLException {
        return new ReconciliationService.ReconTicket(
                rs.getString("id"),
                rs.getString("batch_id"),
                rs.getLong("recon_item_id"),
                rs.getString("diff_type"),
                rs.getString("status"),
                rs.getString("remark"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                rs.getString("resolved_by"),
                rs.getTimestamp("resolved_at") == null
                        ? null
                        : rs.getTimestamp("resolved_at").toInstant());
    }

    /** 指定状态的差错工单数量，供积压指标使用。 */
    public long countTicketsByStatus(String status) {
        Long count = jdbc.sql("SELECT COUNT(*) FROM recon_diff_ticket WHERE status = :status")
                .param("status", status)
                .query(Long.class)
                .single();
        return count == null ? 0 : count;
    }

    /** 指定状态中最早创建的工单时间；无记录时为空。 */
    public Optional<Instant> oldestTicketCreatedAt(String status) {
        List<Timestamp> rows = jdbc.sql("SELECT MIN(created_at) FROM recon_diff_ticket WHERE status = :status")
                .param("status", status)
                .query((rs, rowNum) -> rs.getTimestamp(1))
                .list();
        return rows.isEmpty()
                ? Optional.empty()
                : Optional.ofNullable(rows.get(0)).map(Timestamp::toInstant);
    }

    /** 本地成功流水，{@code bizNo} 为渠道交易号，{@code merchantId} 为支付单归属商户。 */
    public record LocalRecord(
            ChannelStatementPort.Kind kind,
            String bizNo,
            String merchantId,
            long amountMinor,
            String currency,
            String status) {}
}
