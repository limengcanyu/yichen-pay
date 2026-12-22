package io.github.rock.yichen.pay.app.console;

/**
 * 账本一致性差异类型（ADR 0063、ADR 0089）：枚举顺序即判定顺序。
 *
 * <p>缺失必须先于不平、不平必须先于金额不符：一张缺失的凭证借方合计是 0，若不先判缺失，
 * 所有「没记账」都会落到金额不符，把处置动作从「补账」误导向「改数」。
 *
 * <p>{@link #ORPHAN_ENTRY} 是反向扫描（凭证 → 单据），不参与上面三条的顺序约束，因此排在末尾：
 * 既不改动前三条的既有位置，也保住 {@code byIssue} 前三项的数组顺序。
 */
public enum LedgerIntegrityIssue {
    /** 单据成功但没有对应凭证。 */
    MISSING_ENTRY,
    /** 凭证存在但借贷不平。 */
    UNBALANCED_ENTRY,
    /** 凭证借贷平衡，但借方合计与单据金额不一致。 */
    AMOUNT_MISMATCH,
    /** 凭证存在但对应业务单不存在：钱记了，单没了（ADR 0089）。 */
    ORPHAN_ENTRY
}
