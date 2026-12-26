package io.github.rock.yichen.pay.core.reconciliation;

import java.util.Set;

/**
 * 对账比对结论。本地单与渠道流水逐笔比对后各自落一个值，口径同时被对账页、差异工单与结算出账闸门使用。
 *
 * <p>{@code MATCHED} 之外的任一类都会生成差异工单；结算出账闸门按 {@code MATCHED} 之外是否存在判断
 * 能否出账（ADR 0098）。</p>
 */
public enum ReconciliationDiffType {

    /** 本地与渠道一致：金额、币种与渠道状态都相符。 */
    MATCHED,
    /** 本地有、渠道无。多为渠道尚未结算或漏推流水，处置方向是核对渠道账单。 */
    LOCAL_ONLY,
    /** 渠道有、本地无。多为渠道已收款而本地漏记，处置方向是补单或查回调丢失。 */
    CHANNEL_ONLY,
    /** 金额或币种不符。处置方向是核对渠道实际收款额。 */
    AMOUNT_MISMATCH,
    /** 金额一致但渠道状态不是成功。处置方向是确认渠道侧的终态。 */
    STATUS_MISMATCH;

    /** 会生成差异工单的类别：除 {@code MATCHED} 之外全部。 */
    public static final Set<ReconciliationDiffType> DIFFS =
            Set.of(LOCAL_ONLY, CHANNEL_ONLY, AMOUNT_MISMATCH, STATUS_MISMATCH);
}
