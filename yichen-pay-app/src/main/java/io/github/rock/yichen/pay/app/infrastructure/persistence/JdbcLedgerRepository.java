package io.github.rock.yichen.pay.app.infrastructure.persistence;

import io.github.rock.yichen.pay.core.port.LedgerPort;
import java.sql.Timestamp;
import java.time.Clock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 复式记账持久化。凭证号做主键，重复入账直接忽略。
 */
@Repository
public class JdbcLedgerRepository implements LedgerPort {

    private final JdbcClient jdbc;
    private final Clock clock;

    public JdbcLedgerRepository(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public boolean exists(String entryNo) {
        // 主键点查：凭证号是 journal_entry 的主键，不需要额外索引
        return jdbc.sql("SELECT 1 FROM journal_entry WHERE entry_no = :entryNo LIMIT 1")
                .param("entryNo", entryNo)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    @Override
    public void post(JournalEntry entry) {
        int inserted = jdbc.sql(
                        """
                        INSERT INTO journal_entry (entry_no, occurred_at, created_at)
                        VALUES (:entryNo, :occurredAt, :createdAt)
                        ON CONFLICT (entry_no) DO NOTHING
                        """)
                .param("entryNo", entry.entryNo())
                .param("occurredAt", Timestamp.from(entry.occurredAt()))
                .param("createdAt", Timestamp.from(clock.instant()))
                .update();
        if (inserted == 0) {
            return;
        }

        for (LedgerLine line : entry.lines()) {
            jdbc.sql(
                            """
                            INSERT INTO journal_line (entry_no, account_code, direction, amount_minor, currency)
                            VALUES (:entryNo, :accountCode, :direction, :amountMinor, :currency)
                            """)
                    .param("entryNo", entry.entryNo())
                    .param("accountCode", line.accountCode())
                    .param("direction", line.direction().name())
                    .param("amountMinor", line.amount().minorUnits())
                    .param("currency", line.amount().currency().getCurrencyCode())
                    .update();
        }
    }
}
