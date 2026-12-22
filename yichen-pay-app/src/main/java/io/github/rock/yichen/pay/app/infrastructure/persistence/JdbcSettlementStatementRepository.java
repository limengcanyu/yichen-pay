package io.github.rock.yichen.pay.app.infrastructure.persistence;

import io.github.rock.yichen.pay.app.settlement.SettlementStatement;
import io.github.rock.yichen.pay.app.settlement.SettlementStatementRepository;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 结算对账单仓储（ADR 0096）。只写一次、只读不改：快照一旦落库就不该被任何路径改写。
 */
@Repository
public class JdbcSettlementStatementRepository implements SettlementStatementRepository {

    private final JdbcClient jdbc;

    public JdbcSettlementStatementRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(SettlementStatement statement, List<SettlementStatement.Item> items) {
        jdbc.sql(
                        """
                        INSERT INTO settlement_statement (id, batch_id, merchant_id, currency, period_start,
                            period_end, paid_minor, refunded_minor, net_minor, item_count, batch_status,
                            journal_entry_no, reversal_entry_no, generated_at, generated_by)
                        VALUES (:id, :batchId, :merchantId, :currency, :periodStart, :periodEnd, :paidMinor,
                            :refundedMinor, :netMinor, :itemCount, :batchStatus, :journalEntryNo,
                            :reversalEntryNo, :generatedAt, :generatedBy)
                        """)
                .param("id", statement.id())
                .param("batchId", statement.batchId())
                .param("merchantId", statement.merchantId())
                .param("currency", statement.currency())
                .param("periodStart", statement.periodStart())
                .param("periodEnd", statement.periodEnd())
                .param("paidMinor", statement.paidMinor())
                .param("refundedMinor", statement.refundedMinor())
                .param("netMinor", statement.netMinor())
                .param("itemCount", statement.itemCount())
                .param("batchStatus", statement.batchStatus())
                .param("journalEntryNo", statement.journalEntryNo())
                .param("reversalEntryNo", statement.reversalEntryNo())
                .param("generatedAt", Timestamp.from(statement.generatedAt()))
                .param("generatedBy", statement.generatedBy())
                .update();
        for (SettlementStatement.Item item : items) {
            jdbc.sql(
                            """
                            INSERT INTO settlement_statement_item (statement_id, line_no, entry_no, kind,
                                amount_minor, currency, occurred_at)
                            VALUES (:statementId, :lineNo, :entryNo, :kind, :amountMinor, :currency, :occurredAt)
                            """)
                    .param("statementId", statement.id())
                    .param("lineNo", item.lineNo())
                    .param("entryNo", item.entryNo())
                    .param("kind", item.kind())
                    .param("amountMinor", item.amountMinor())
                    .param("currency", item.currency())
                    .param("occurredAt", Timestamp.from(item.occurredAt()))
                    .update();
        }
    }

    @Override
    public Optional<SettlementStatement> findById(String statementId) {
        return jdbc.sql(
                        """
                        SELECT id, batch_id, merchant_id, currency, period_start, period_end, paid_minor,
                               refunded_minor, net_minor, item_count, batch_status, journal_entry_no,
                               reversal_entry_no, generated_at, generated_by
                        FROM settlement_statement WHERE id = :id
                        """)
                .param("id", statementId)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public List<SettlementStatement> listByBatch(String batchId, int limit) {
        return jdbc.sql(
                        """
                        SELECT id, batch_id, merchant_id, currency, period_start, period_end, paid_minor,
                               refunded_minor, net_minor, item_count, batch_status, journal_entry_no,
                               reversal_entry_no, generated_at, generated_by
                        FROM settlement_statement WHERE batch_id = :batchId
                        ORDER BY generated_at DESC, id DESC
                        LIMIT :limit
                        """)
                .param("batchId", batchId)
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public List<SettlementStatement.Item> items(String statementId) {
        return jdbc.sql(
                        """
                        SELECT line_no, entry_no, kind, amount_minor, currency, occurred_at
                        FROM settlement_statement_item WHERE statement_id = :statementId ORDER BY line_no
                        """)
                .param("statementId", statementId)
                .query((rs, rowNum) -> new SettlementStatement.Item(
                        rs.getInt("line_no"),
                        rs.getString("entry_no"),
                        rs.getString("kind"),
                        rs.getLong("amount_minor"),
                        rs.getString("currency"),
                        rs.getTimestamp("occurred_at").toInstant()))
                .list();
    }

    private static SettlementStatement map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new SettlementStatement(
                rs.getString("id"),
                rs.getString("batch_id"),
                rs.getString("merchant_id"),
                rs.getString("currency"),
                rs.getObject("period_start", LocalDate.class),
                rs.getObject("period_end", LocalDate.class),
                rs.getLong("paid_minor"),
                rs.getLong("refunded_minor"),
                rs.getLong("net_minor"),
                rs.getInt("item_count"),
                rs.getString("batch_status"),
                rs.getString("journal_entry_no"),
                rs.getString("reversal_entry_no"),
                rs.getTimestamp("generated_at").toInstant(),
                rs.getString("generated_by"));
    }
}
