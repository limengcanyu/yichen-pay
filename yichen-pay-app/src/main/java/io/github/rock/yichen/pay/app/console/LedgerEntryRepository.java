package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.LedgerPort;
import io.github.rock.yichen.pay.ledger.PaymentPosting;
import java.sql.Timestamp;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 账本凭证的只读查询（ADR 0124）：红冲要把原凭证的分录照抄后反向，所以必须先读得出来。
 *
 * <p>只读、只服务控制台，所以不进 {@code core.port}——{@link LedgerPort} 保持「只能写」的窄边界，
 * 账本写入路径依旧只有一条。</p>
 *
 * <p>{@link #isReversed(String)} 靠凭证号推导（{@code JE-REVERSAL-<原凭证号>} 是否存在），
 * 不新增表列：红冲凭证号是确定的，存在性就是唯一性。</p>
 */
@Component
public class LedgerEntryRepository {

    private final JdbcClient jdbc;

    public LedgerEntryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 读一张完整凭证（含全部分录）；不存在返回空。 */
    public Optional<LedgerPort.JournalEntry> find(String entryNo) {
        // subject_no 必须一起读回：红冲凭证要继承它，否则红冲之后「按单号取家族」会漏掉红冲本身（ADR 0128）
        Optional<JournalRow> head = jdbc.sql(
                        "SELECT occurred_at, subject_no FROM journal_entry WHERE entry_no = :entryNo")
                .param("entryNo", entryNo)
                .query((rs, rowNum) -> new JournalRow(rs.getTimestamp("occurred_at"), rs.getString("subject_no")))
                .optional();
        if (head.isEmpty()) {
            return Optional.empty();
        }
        List<LedgerPort.LedgerLine> lines = jdbc.sql(
                        """
                        SELECT account_code, direction, amount_minor, currency
                        FROM journal_line
                        WHERE entry_no = :entryNo
                        ORDER BY id
                        """)
                .param("entryNo", entryNo)
                .query((rs, rowNum) -> new LedgerPort.LedgerLine(
                        rs.getString("account_code"),
                        LedgerPort.Direction.valueOf(rs.getString("direction")),
                        Money.ofMinor(rs.getLong("amount_minor"), Currency.getInstance(rs.getString("currency")))))
                .list();
        return Optional.of(new LedgerPort.JournalEntry(
                entryNo, head.get().subjectNo(), lines, head.get().occurredAt().toInstant()));
    }

    /** 凭证头部的两列：业务时间与主题单号。 */
    private record JournalRow(Timestamp occurredAt, String subjectNo) {}

    /**
     * 锁住一张凭证的行（ADR 0133）。
     *
     * <p>红冲的「是否已冲过」判断必须在锁内做，否则两个管理员同时点红冲时，两边都读到「未冲」，
     * 一张写成功、另一张被主键 {@code ON CONFLICT DO NOTHING} 静默吞掉——接口回 200，账上只有一张，
     * 人以为自己点的那次生效了。</p>
     *
     * <p>同一张业务单上的凭证已经由业务单行锁（{@link LedgerTargetLock}）串行化，这一行补的是另一半：
     * <b>孤儿凭证</b>（{@code subject_no} 指向已不存在的单据）锁不到业务单行，只能靠凭证行锁。
     * 实测过——去掉下面这行 {@code FOR UPDATE}，孤儿凭证的并发红冲用例立刻变红。</p>
     *
     * <p>顺序固定为「业务单行 → 凭证行」，与补账、回调一致。</p>
     */
    public void lockEntry(String entryNo) {
        jdbc.sql("SELECT entry_no FROM journal_entry WHERE entry_no = :entryNo FOR UPDATE")
                .param("entryNo", entryNo)
                .query(String.class)
                .optional();
    }

    /** 这张凭证是否已被红冲。 */
    public boolean isReversed(String entryNo) {
        return Boolean.TRUE.equals(jdbc.sql("SELECT EXISTS (SELECT 1 FROM journal_entry WHERE entry_no = :reversalNo)")
                .param("reversalNo", PaymentPosting.REVERSAL_ENTRY_PREFIX + entryNo)
                .query(Boolean.class)
                .single());
    }
}
