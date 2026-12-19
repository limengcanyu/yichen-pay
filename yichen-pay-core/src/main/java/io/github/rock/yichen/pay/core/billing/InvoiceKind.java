package io.github.rock.yichen.pay.core.billing;

/**
 * 账单类型：按期账单与升级补差账单（ADR 0052）。
 * <p>
 * 补差账单的账期是 {@code [变更时刻, 当期账期结束)}，与按期账单并存，不合并、不覆盖。
 */
public enum InvoiceKind {
    /** 一个完整账期的应收。 */
    PERIOD,
    /** 升级换套餐产生的一次性补差。 */
    PRORATION
}
