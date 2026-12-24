package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.money.Money;
import java.time.Instant;
import java.util.List;

/**
 * 复式记账端口。一张凭证必须借贷平衡，不平衡的凭证无法入账。
 */
public interface LedgerPort {

    void post(JournalEntry entry);

    /**
     * 这张凭证是否已在账上（ADR 0126）。
     *
     * <p>只回答「凭证存在」这一事实，不回答「这笔钱记没记」——那是调用方按凭证号规则拼出候选后的判断。
     * 端口不认识 {@code JE-MANUAL-} 这类前缀，凭证号规则的归属在 {@code PaymentPosting}。</p>
     */
    boolean exists(String entryNo);

    /**
     * 同一张业务单在账上的全部凭证号，含红冲（ADR 0128）。
     *
     * <p>凭证号从此不承担归集职责：主题单号落在 {@code JournalEntry.subjectNo()} 列上，按它取家族即可。
     * 一张业务单会有多张凭证的场景是「红冲之后重新补账」，所以返回的是列表而不是单值。
     * 口径判定（是否还有未被红冲的一张）留给调用方——红冲的指向仍由凭证号前缀表达。</p>
     */
    List<String> findEntryNosBySubject(String subjectNo);

    enum Direction {
        DEBIT,
        CREDIT
    }

    record LedgerLine(String accountCode, Direction direction, Money amount) {

        public LedgerLine {
            if (accountCode == null || accountCode.isBlank()) {
                throw new IllegalArgumentException("账户编码不能为空");
            }
            if (direction == null) {
                throw new IllegalArgumentException("借贷方向不能为空");
            }
            if (amount == null) {
                throw new IllegalArgumentException("分录金额不能为空");
            }
            if (amount.isZero()) {
                throw new IllegalArgumentException("分录金额必须大于 0");
            }
        }
    }

    /**
     * @param entryNo 凭证号，人读前缀 + 业务单号（人工补账重复时带 {@code #n} 序号）
     * @param subjectNo 归属的业务单号（ADR 0128）；结算等不属于业务单的凭证为空
     */
    record JournalEntry(String entryNo, String subjectNo, List<LedgerLine> lines, Instant occurredAt) {

        /** 不属于业务单的凭证（结算、冲销结算）用这个构造，{@code subjectNo} 留空。 */
        public JournalEntry(String entryNo, List<LedgerLine> lines, Instant occurredAt) {
            this(entryNo, null, lines, occurredAt);
        }

        public JournalEntry {
            if (entryNo == null || entryNo.isBlank()) {
                throw new IllegalArgumentException("凭证号不能为空");
            }
            if (lines == null || lines.size() < 2) {
                throw new IllegalArgumentException("凭证至少需要两条分录");
            }
            if (occurredAt == null) {
                throw new IllegalArgumentException("业务时间不能为空");
            }
            lines = List.copyOf(lines);
            Money debit = sum(lines, Direction.DEBIT);
            Money credit = sum(lines, Direction.CREDIT);
            if (debit == null || credit == null || !debit.equals(credit)) {
                throw new IllegalArgumentException("凭证借贷不平衡");
            }
        }

        private static Money sum(List<LedgerLine> lines, Direction direction) {
            Money total = null;
            for (LedgerLine line : lines) {
                if (line.direction() == direction) {
                    total = total == null ? line.amount() : total.plus(line.amount());
                }
            }
            return total;
        }
    }
}
