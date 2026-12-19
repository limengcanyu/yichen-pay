package io.github.rock.yichen.pay.core.billing;

/**
 * 账期单位：天数（等长平移）或自然月。
 * <p>
 * 自然月按日历月推进并做月末钳制（1/31 + 1 个月 = 2/28 或 2/29，见 ADR 0049）。
 */
public enum PeriodUnit {
    /** 等长天数，{@code length} 为天数。 */
    DAY,
    /** 自然月，{@code length} 为月数。 */
    MONTH;

    /** 解析单位标识，大小写不敏感；空值或未知值返回 {@code null}。 */
    public static PeriodUnit parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
