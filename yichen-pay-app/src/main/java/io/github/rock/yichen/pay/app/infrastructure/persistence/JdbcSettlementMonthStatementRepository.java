package io.github.rock.yichen.pay.app.infrastructure.persistence;

import io.github.rock.yichen.pay.app.settlement.SettlementMonthStatement;
import io.github.rock.yichen.pay.app.settlement.SettlementMonthStatementRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 月度对账单仓储（ADR 0100）。只写一次、只读不改：快照一旦落库就不该被任何路径改写。
 */
@Repository
public class JdbcSettlementMonthStatementRepository implements SettlementMonthStatementRepository {

    private static final String HEAD_COLUMNS =
            """
            id, merchant_id, currency, month, month_start, month_end_exclusive, settled_count,
            settled_minor, reversed_count, reversed_minor, net_minor, event_count, generated_at, generated_by
            """;

    private final JdbcClient jdbc;

    public JdbcSettlementMonthStatementRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(SettlementMonthStatement statement, List<SettlementMonthStatement.Item> items) {
        jdbc.sql(
                        """
                        INSERT INTO settlement_month_statement (id, merchant_id, currency, month, month_start,
                            month_end_exclusive, settled_count, settled_minor, reversed_count, reversed_minor,
                            net_minor, event_count, generated_at, generated_by)
                        VALUES (:id, :merchantId, :currency, :month, :monthStart, :monthEndExclusive,
                            :settledCount, :settledMinor, :reversedCount, :reversedMinor, :netMinor,
                            :eventCount, :generatedAt, :generatedBy)
                        """)
                .param("id", statement.id())
                .param("merchantId", statement.merchantId())
                .param("currency", statement.currency())
                .param("month", statement.month())
                .param("monthStart", statement.monthStart())
                .param("monthEndExclusive", statement.monthEndExclusive())
                .param("settledCount", statement.settledCount())
                .param("settledMinor", statement.settledMinor())
                .param("reversedCount", statement.reversedCount())
                .param("reversedMinor", statement.reversedMinor())
                .param("netMinor", statement.netMinor())
                .param("eventCount", statement.eventCount())
                .param("generatedAt", Timestamp.from(statement.generatedAt()))
                .param("generatedBy", statement.generatedBy())
                .update();
        for (SettlementMonthStatement.Item item : items) {
            jdbc.sql(
                            """
                            INSERT INTO settlement_month_statement_item (statement_id, line_no, direction,
                                batch_id, batch_status, currency, period_start, period_end, net_minor,
                                journal_entry_no, reversal_entry_no, occurred_at)
                            VALUES (:statementId, :lineNo, :direction, :batchId, :batchStatus, :currency,
                                :periodStart, :periodEnd, :netMinor, :journalEntryNo, :reversalEntryNo, :occurredAt)
                            """)
                    .param("statementId", statement.id())
                    .param("lineNo", item.lineNo())
                    .param("direction", item.direction())
                    .param("batchId", item.batchId())
                    .param("batchStatus", item.batchStatus())
                    .param("currency", item.currency())
                    .param("periodStart", item.periodStart())
                    .param("periodEnd", item.periodEnd())
                    .param("netMinor", item.netMinor())
                    .param("journalEntryNo", item.journalEntryNo())
                    .param("reversalEntryNo", item.reversalEntryNo())
                    .param("occurredAt", Timestamp.from(item.occurredAt()))
                    .update();
        }
    }

    @Override
    public Optional<SettlementMonthStatement> findById(String statementId) {
        return jdbc.sql("SELECT " + HEAD_COLUMNS + " FROM settlement_month_statement WHERE id = :id")
                .param("id", statementId)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public Optional<SettlementMonthStatement> findByFingerprint(
            String merchantId, String month, String currency, int eventCount, long settledMinor, long reversedMinor) {
        return jdbc.sql(
                        "SELECT "
                                + HEAD_COLUMNS
                                + """
                         FROM settlement_month_statement
                         WHERE merchant_id = :merchantId AND month = :month AND currency = :currency
                           AND event_count = :eventCount AND settled_minor = :settledMinor
                           AND reversed_minor = :reversedMinor
                         ORDER BY generated_at DESC, id DESC
                         LIMIT 1
                        """)
                .param("merchantId", merchantId)
                .param("month", month)
                .param("currency", currency)
                .param("eventCount", eventCount)
                .param("settledMinor", settledMinor)
                .param("reversedMinor", reversedMinor)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public List<SettlementMonthStatement> list(String merchantId, String month, String currency, int limit) {
        StringBuilder sql =
                new StringBuilder("SELECT " + HEAD_COLUMNS + " FROM settlement_month_statement WHERE 1 = 1");
        if (merchantId != null) {
            sql.append(" AND merchant_id = :merchantId");
        }
        if (month != null) {
            sql.append(" AND month = :month");
        }
        if (currency != null) {
            sql.append(" AND currency = :currency");
        }
        sql.append(" ORDER BY generated_at DESC, id DESC LIMIT :limit");
        var spec = jdbc.sql(sql.toString());
        if (merchantId != null) {
            spec = spec.param("merchantId", merchantId);
        }
        if (month != null) {
            spec = spec.param("month", month);
        }
        if (currency != null) {
            spec = spec.param("currency", currency);
        }
        return spec.param("limit", limit).query((rs, rowNum) -> map(rs)).list();
    }

    @Override
    public List<SettlementMonthStatement.Item> items(String statementId) {
        return jdbc.sql(
                        """
                        SELECT line_no, direction, batch_id, batch_status, currency, period_start, period_end,
                               net_minor, journal_entry_no, reversal_entry_no, occurred_at
                        FROM settlement_month_statement_item WHERE statement_id = :statementId ORDER BY line_no
                        """)
                .param("statementId", statementId)
                .query((rs, rowNum) -> new SettlementMonthStatement.Item(
                        rs.getInt("line_no"),
                        rs.getString("direction"),
                        rs.getString("batch_id"),
                        rs.getString("batch_status"),
                        rs.getString("currency"),
                        rs.getDate("period_start").toLocalDate(),
                        rs.getDate("period_end").toLocalDate(),
                        rs.getLong("net_minor"),
                        rs.getString("journal_entry_no"),
                        rs.getString("reversal_entry_no"),
                        rs.getTimestamp("occurred_at").toInstant()))
                .list();
    }

    private static SettlementMonthStatement map(ResultSet rs) throws SQLException {
        return new SettlementMonthStatement(
                rs.getString("id"),
                rs.getString("merchant_id"),
                rs.getString("currency"),
                rs.getString("month").trim(),
                rs.getDate("month_start").toLocalDate(),
                rs.getDate("month_end_exclusive").toLocalDate(),
                rs.getInt("settled_count"),
                rs.getLong("settled_minor"),
                rs.getInt("reversed_count"),
                rs.getLong("reversed_minor"),
                rs.getLong("net_minor"),
                rs.getInt("event_count"),
                rs.getTimestamp("generated_at").toInstant(),
                rs.getString("generated_by"));
    }
}
