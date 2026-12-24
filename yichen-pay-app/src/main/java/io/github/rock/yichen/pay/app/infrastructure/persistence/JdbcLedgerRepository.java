package io.github.rock.yichen.pay.app.infrastructure.persistence;

import io.github.rock.yichen.pay.core.port.LedgerPort;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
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
    public List<String> findEntryNosBySubject(String subjectNo) {
        // subject_no 有部分索引；排序交调用方（凭证号里的 #n 序号要按数字排，字符串序在 #10 会错）
        return jdbc.sql(
                        "SELECT entry_no FROM journal_entry WHERE subject_no = :subjectNo ORDER BY created_at, entry_no")
                .param("subjectNo", subjectNo)
                .query(String.class)
                .list();
    }

    @Override
    public void post(JournalEntry entry) {
        int inserted = jdbc.sql(
                        """
                        INSERT INTO journal_entry (entry_no, subject_no, occurred_at, created_at)
                        VALUES (:entryNo, :subjectNo, :occurredAt, :createdAt)
                        ON CONFLICT (entry_no) DO NOTHING
                        """)
                .param("entryNo", entry.entryNo())
                .param("subjectNo", entry.subjectNo())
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
