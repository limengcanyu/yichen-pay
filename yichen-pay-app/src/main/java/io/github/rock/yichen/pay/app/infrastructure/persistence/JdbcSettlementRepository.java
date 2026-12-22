package io.github.rock.yichen.pay.app.infrastructure.persistence;

import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.port.SettlementRepository;
import io.github.rock.yichen.pay.core.settlement.SettlementBatch;
import io.github.rock.yichen.pay.core.settlement.SettlementStatus;
import io.github.rock.yichen.pay.ledger.ChartOfAccounts;
import io.github.rock.yichen.pay.ledger.PaymentPosting;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 结算批次仓储（ADR 0092）。
 *
 * <p>候选凭证的归属沿用 M61-4 的口径：凭证号前缀 → 单号 → {@code payment_order.merchant_id}
 * （退款经 {@code refund_order → payment_order} 回溯）。<b>账本没有业务外键，这条链路是唯一的归属来源</b>，
 * 改记账规则（前缀或科目）必须同步改这里。</p>
 */
@Repository
public class JdbcSettlementRepository implements SettlementRepository {

    /** 结算只认 {@code 2201 商户待结算}：每张凭证在该科目恰好一行，取两个科目会翻倍（ADR 0091）。 */
    private static final String PAYABLE = ChartOfAccounts.MERCHANT_PAYABLE.code();

    /** 冲突清单只需够人看懂，不把整个区间拉回来。 */
    private static final int CONFLICT_SAMPLE = 20;

    private final JdbcClient jdbc;
    private final String attributedCte;
    private final int payOffset = PaymentPosting.PAYMENT_ENTRY_PREFIX.length() + 1;
    private final int refundOffset = PaymentPosting.REFUND_ENTRY_PREFIX.length() + 1;

    public JdbcSettlementRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.attributedCte = attributedCte();
    }

    @Override
    public void insert(SettlementBatch batch, List<SettlementBatch.Item> items) {
        jdbc.sql(
                        """
                        INSERT INTO settlement_batch (id, merchant_id, currency, period_start, period_end,
                                                      paid_minor, refunded_minor, item_count, status, void_reason,
                                                      created_at, updated_at, version)
                        VALUES (:id, :merchantId, :currency, :periodStart, :periodEnd,
                                :paidMinor, :refundedMinor, :itemCount, :status, :voidReason,
                                :createdAt, :updatedAt, :version)""")
                .param("id", batch.id())
                .param("merchantId", batch.merchantId())
                .param("currency", batch.currency())
                .param("periodStart", batch.periodStart())
                .param("periodEnd", batch.periodEnd())
                .param("paidMinor", batch.paidMinor())
                .param("refundedMinor", batch.refundedMinor())
                .param("itemCount", batch.itemCount())
                .param("status", batch.status().name())
                .param("voidReason", batch.voidReason())
                .param("createdAt", Timestamp.from(batch.createdAt()))
                .param("updatedAt", Timestamp.from(batch.updatedAt()))
                .param("version", batch.version())
                .update();
        for (SettlementBatch.Item item : items) {
            jdbc.sql(
                            """
                            INSERT INTO settlement_item (batch_id, entry_no, kind, amount_minor, currency, occurred_at)
                            VALUES (:batchId, :entryNo, :kind, :amountMinor, :currency, :occurredAt)""")
                    .param("batchId", batch.id())
                    .param("entryNo", item.entryNo())
                    .param("kind", item.kind().name())
                    .param("amountMinor", item.amountMinor())
                    .param("currency", item.currency())
                    .param("occurredAt", Timestamp.from(item.occurredAt()))
                    .update();
        }
    }

    @Override
    public Optional<SettlementBatch> findById(String id) {
        return jdbc.sql("SELECT * FROM settlement_batch WHERE id = :id")
                .param("id", id)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public List<SettlementBatch> list(String merchantId, String status, String currency, int limit) {
        return jdbc.sql(
                        """
                        SELECT * FROM settlement_batch
                        -- 三个过滤条件都可空：PostgreSQL 无法从 `:p IS NULL` 推断参数类型，
                        -- 必须显式 CAST，否则未传过滤条件时直接 500（could not determine data type）
                        WHERE (CAST(:merchantId AS VARCHAR) IS NULL OR merchant_id = CAST(:merchantId AS VARCHAR))
                          AND (CAST(:status AS VARCHAR) IS NULL OR status = CAST(:status AS VARCHAR))
                          AND (CAST(:currency AS VARCHAR) IS NULL OR currency = CAST(:currency AS VARCHAR))
                        ORDER BY created_at DESC, id DESC
                        LIMIT :limit""")
                .param("merchantId", merchantId)
                .param("status", status)
                .param("currency", currency)
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public Optional<SettlementBatch> findByPeriod(
            String merchantId, String currency, LocalDate periodStart, LocalDate periodEnd) {
        return jdbc.sql(
                        """
                        SELECT * FROM settlement_batch
                        WHERE merchant_id = :merchantId AND currency = :currency
                          AND period_start = :periodStart AND period_end = :periodEnd""")
                .param("merchantId", merchantId)
                .param("currency", currency)
                .param("periodStart", periodStart)
                .param("periodEnd", periodEnd)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public void update(SettlementBatch batch) {
        int rows = jdbc.sql(
                        """
                        UPDATE settlement_batch
                        SET status = :status, void_reason = :voidReason, settled_at = :settledAt,
                            journal_entry_no = :journalEntryNo, reversed_at = :reversedAt,
                            reversal_entry_no = :reversalEntryNo, reversal_reason = :reversalReason,
                            updated_at = :updatedAt, version = version + 1
                        WHERE id = :id AND version = :version""")
                .param("status", batch.status().name())
                .param("voidReason", batch.voidReason())
                .param("settledAt", batch.settledAt() == null ? null : Timestamp.from(batch.settledAt()))
                .param("journalEntryNo", batch.journalEntryNo())
                .param("reversedAt", batch.reversedAt() == null ? null : Timestamp.from(batch.reversedAt()))
                .param("reversalEntryNo", batch.reversalEntryNo())
                .param("reversalReason", batch.reversalReason())
                .param("updatedAt", Timestamp.from(batch.updatedAt()))
                .param("id", batch.id())
                .param("version", batch.version())
                .update();
        if (rows == 0) {
            throw new OptimisticLockConflictException("结算批次已被并发修改: " + batch.id());
        }
    }

    @Override
    public void voidAndRelease(SettlementBatch batch) {
        int rows = jdbc.sql(
                        """
                        UPDATE settlement_batch
                        SET status = :status, void_reason = :voidReason, updated_at = :updatedAt, version = version + 1
                        WHERE id = :id AND version = :version""")
                .param("status", batch.status().name())
                .param("voidReason", batch.voidReason())
                .param("updatedAt", Timestamp.from(batch.updatedAt()))
                .param("id", batch.id())
                .param("version", batch.version())
                .update();
        if (rows == 0) {
            throw new OptimisticLockConflictException("结算批次已被并发修改: " + batch.id());
        }
        releaseItems(batch);
    }

    /**
     * 冲红并释放（ADR 0095）：状态与冲红字段一起写，明细同样只打释放时间。
     *
     * <p>没有并进 {@link #voidAndRelease}：作废只要原因、冲红要原因也要反向凭证号，
     * 合成一个「任意状态更新 + 释放」的重载会把「哪种状态该带哪些字段」降级成调用方的口头约定。</p>
     */
    @Override
    public void reverseAndRelease(SettlementBatch batch) {
        int rows = jdbc.sql(
                        """
                        UPDATE settlement_batch
                        SET status = :status, reversed_at = :reversedAt, reversal_entry_no = :reversalEntryNo,
                            reversal_reason = :reversalReason, updated_at = :updatedAt, version = version + 1
                        WHERE id = :id AND version = :version""")
                .param("status", batch.status().name())
                .param("reversedAt", Timestamp.from(batch.reversedAt()))
                .param("reversalEntryNo", batch.reversalEntryNo())
                .param("reversalReason", batch.reversalReason())
                .param("updatedAt", Timestamp.from(batch.updatedAt()))
                .param("id", batch.id())
                .param("version", batch.version())
                .update();
        if (rows == 0) {
            throw new OptimisticLockConflictException("结算批次已被并发修改: " + batch.id());
        }
        releaseItems(batch);
    }

    /** 明细不删（要留证据），只打上释放时间：部分唯一索引随之失效，凭证可以进新批次。 */
    private void releaseItems(SettlementBatch batch) {
        jdbc.sql(
                        "UPDATE settlement_item SET released_at = :releasedAt WHERE batch_id = :batchId AND released_at IS NULL")
                .param("releasedAt", Timestamp.from(batch.updatedAt()))
                .param("batchId", batch.id())
                .update();
    }

    @Override
    public List<SettlementBatch.Item> items(String batchId) {
        return jdbc.sql(
                        """
                        SELECT entry_no, kind, amount_minor, currency, occurred_at
                        FROM settlement_item WHERE batch_id = :batchId
                        ORDER BY occurred_at, entry_no""")
                .param("batchId", batchId)
                .query((rs, rowNum) -> mapItem(rs))
                .list();
    }

    @Override
    public List<String> settledEntryNos(
            String merchantId, String currency, Instant fromInclusive, Instant toExclusive) {
        return jdbc.sql(attributedCte
                        + """
                        SELECT DISTINCT a.entry_no
                        FROM attributed a
                        JOIN settlement_item si ON si.entry_no = a.entry_no AND si.released_at IS NULL
                        WHERE a.merchant_id = :merchantId AND a.currency = :currency
                        ORDER BY a.entry_no
                        LIMIT %d"""
                                .formatted(CONFLICT_SAMPLE))
                .param("payLike", PaymentPosting.PAYMENT_ENTRY_PREFIX + "%")
                .param("refundLike", PaymentPosting.REFUND_ENTRY_PREFIX + "%")
                .param("payable", PAYABLE)
                .param("from", Timestamp.from(fromInclusive))
                .param("to", Timestamp.from(toExclusive))
                .param("merchantId", merchantId)
                .param("currency", currency)
                .query(String.class)
                .list();
    }

    @Override
    public List<SettlementBatch.Item> candidates(
            String merchantId, String currency, Instant fromInclusive, Instant toExclusive) {
        return jdbc.sql(
                        attributedCte
                                + """
                        SELECT a.entry_no, a.kind, a.amount_minor, a.currency, a.occurred_at
                        FROM attributed a
                        WHERE a.merchant_id = :merchantId AND a.currency = :currency
                        ORDER BY a.occurred_at, a.entry_no""")
                .param("payLike", PaymentPosting.PAYMENT_ENTRY_PREFIX + "%")
                .param("refundLike", PaymentPosting.REFUND_ENTRY_PREFIX + "%")
                .param("payable", PAYABLE)
                .param("from", Timestamp.from(fromInclusive))
                .param("to", Timestamp.from(toExclusive))
                .param("merchantId", merchantId)
                .param("currency", currency)
                .query((rs, rowNum) -> mapItem(rs))
                .list();
    }

    /**
     * 公共前缀：把区间内的账本行按凭证号前缀拆成「单号 + 支付/退款」，再回溯到商户。
     *
     * <p>{@code substring} 的偏移量是常量（取决于前缀长度），不能做绑定参数，只能用格式化拼接。</p>
     */
    private String attributedCte() {
        return """
                WITH tagged AS (
                    SELECT je.entry_no,
                           je.occurred_at,
                           jl.currency,
                           jl.amount_minor,
                           je.entry_no LIKE :payLike AS is_payment,
                           CASE WHEN je.entry_no LIKE :payLike
                                THEN substring(je.entry_no FROM %1$d)
                                ELSE substring(je.entry_no FROM %2$d) END AS order_id
                    FROM journal_entry je
                    JOIN journal_line jl ON jl.entry_no = je.entry_no
                    WHERE jl.account_code = :payable
                      AND je.occurred_at >= :from
                      AND je.occurred_at < :to
                      AND (je.entry_no LIKE :payLike OR je.entry_no LIKE :refundLike)
                ),
                attributed AS (
                    SELECT t.entry_no,
                           t.occurred_at,
                           t.currency,
                           t.amount_minor,
                           CASE WHEN t.is_payment THEN 'PAYMENT' ELSE 'REFUND' END AS kind,
                           COALESCE(po.merchant_id, rp.merchant_id) AS merchant_id
                    FROM tagged t
                    LEFT JOIN payment_order po ON t.is_payment AND po.id = t.order_id
                    LEFT JOIN refund_order ro ON NOT t.is_payment AND ro.id = t.order_id
                    LEFT JOIN payment_order rp ON rp.id = ro.payment_order_id
                )
                """
                .formatted(payOffset, refundOffset);
    }

    private static SettlementBatch map(ResultSet rs) throws SQLException {
        return SettlementBatch.restore(
                rs.getString("id"),
                rs.getString("merchant_id"),
                rs.getString("currency"),
                rs.getObject("period_start", LocalDate.class),
                rs.getObject("period_end", LocalDate.class),
                rs.getLong("paid_minor"),
                rs.getLong("refunded_minor"),
                rs.getInt("item_count"),
                SettlementStatus.valueOf(rs.getString("status")),
                rs.getString("void_reason"),
                rs.getTimestamp("settled_at") == null
                        ? null
                        : rs.getTimestamp("settled_at").toInstant(),
                rs.getString("journal_entry_no"),
                rs.getTimestamp("reversed_at") == null
                        ? null
                        : rs.getTimestamp("reversed_at").toInstant(),
                rs.getString("reversal_entry_no"),
                rs.getString("reversal_reason"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                rs.getLong("version"));
    }

    private static SettlementBatch.Item mapItem(ResultSet rs) throws SQLException {
        return new SettlementBatch.Item(
                rs.getString("entry_no"),
                SettlementBatch.ItemKind.valueOf(rs.getString("kind")),
                rs.getLong("amount_minor"),
                rs.getString("currency"),
                rs.getTimestamp("occurred_at").toInstant());
    }
}
