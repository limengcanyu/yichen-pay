package io.github.rock.yichen.pay.core.billing;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Objects;
import java.util.Optional;

/**
 * 账期规则值对象：{@link PeriodUnit#DAY} 按天数等长平移，{@link PeriodUnit#MONTH} 按自然月推进（ADR 0049）。
 * <p>
 * 自然月按「锚定日」推进：锚定日默认为本次账期开始日的日号，1/31 起一个月是 2/28（闰年 2/29），
 * 再下一个月回到 3/31，不会因为 2 月被钳制而永久漂移到 28 号。时钟时刻（时分秒）保持不变。
 */
public final class BillingPeriod {

    /** 周期上限，防止误填导致的超长账期。 */
    private static final int MAX_LENGTH = 120;

    private final PeriodUnit unit;
    private final int length;

    private BillingPeriod(PeriodUnit unit, int length) {
        this.unit = Objects.requireNonNull(unit, "账期单位不能为空");
        if (length <= 0) {
            throw new IllegalArgumentException("账期长度必须大于 0");
        }
        if (length > MAX_LENGTH) {
            throw new IllegalArgumentException("账期长度不能超过 " + MAX_LENGTH);
        }
        this.length = length;
    }

    public static BillingPeriod days(int days) {
        return new BillingPeriod(PeriodUnit.DAY, days);
    }

    public static BillingPeriod months(int months) {
        return new BillingPeriod(PeriodUnit.MONTH, months);
    }

    /** 按单位与长度构造；单位未知或长度非法时抛 {@link IllegalArgumentException}。 */
    public static BillingPeriod of(String unit, int length) {
        PeriodUnit parsed = PeriodUnit.parse(unit);
        if (parsed == null) {
            throw new IllegalArgumentException("未知账期单位: " + unit);
        }
        return new BillingPeriod(parsed, length);
    }

    /** 可空版本：单位为空时返回 {@link Optional#empty()}，长度非法仍抛异常。 */
    public static Optional<BillingPeriod> fromNullable(String unit, Integer length) {
        if (unit == null || unit.isBlank() || length == null) {
            return Optional.empty();
        }
        return Optional.of(of(unit, length));
    }

    /**
     * 从 {@code start} 起推一个周期，自然月以 {@code start} 的日号为锚定日。
     *
     * @param zone 自然月推进使用的时区，决定月末钳制落在哪一天
     */
    public Instant nextEnd(Instant start, ZoneId zone) {
        return nextEnd(start, null, zone);
    }

    /**
     * 从 {@code start} 起推一个周期。
     *
     * @param anchorDay 自然月的锚定日（1–31）；为空时取 {@code start} 的日号。锚定日让
     *                  1/31 → 2/28 → 3/31 这样推进，而不是一路漂到 28 号
     * @param zone      自然月推进使用的时区
     */
    public Instant nextEnd(Instant start, Integer anchorDay, ZoneId zone) {
        Objects.requireNonNull(start, "账期开始时间不能为空");
        Objects.requireNonNull(zone, "时区不能为空");
        ZonedDateTime zoned = start.atZone(zone);
        if (unit == PeriodUnit.DAY) {
            return zoned.plusDays(length).toInstant();
        }
        YearMonth targetMonth = YearMonth.from(zoned).plusMonths(length);
        int anchor = anchorDay == null ? zoned.getDayOfMonth() : anchorDay;
        int day = Math.min(anchor, targetMonth.lengthOfMonth());
        LocalTime time = zoned.toLocalTime();
        LocalDate date = targetMonth.atDay(day);
        return ZonedDateTime.of(date, time, zone).toInstant();
    }

    /** 人类可读描述，用于日志与审计，例如「30 天」「1 个月」。 */
    public String describe() {
        return switch (unit) {
            case DAY -> length + " 天";
            case MONTH -> length + " 个月";
        };
    }

    public PeriodUnit unit() {
        return unit;
    }

    public int length() {
        return length;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof BillingPeriod that)) {
            return false;
        }
        return length == that.length && unit == that.unit;
    }

    @Override
    public int hashCode() {
        return Objects.hash(unit, length);
    }

    @Override
    public String toString() {
        return "BillingPeriod{" + unit + " " + length + "}";
    }
}
