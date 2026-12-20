package io.github.rock.yichen.pay.core.billing;

import io.github.rock.yichen.pay.core.money.Money;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * 账期内的按秒折算（ADR 0052）。
 * <p>
 * 只用整数运算：{@code round(amount × remaining / total)} 展开成
 * {@code (amount × remaining + total / 2) / total}，金额上限与账期长度（最大 120 个月）都不会溢出 long。
 */
public final class BillingProration {

    private BillingProration() {}

    /**
     * 账期内剩余时间对应的金额。
     *
     * @param periodAmount 整个账期的金额
     * @param periodStart  账期开始（含）
     * @param periodEnd    账期结束（不含）
     * @param now          折算时刻，必须落在账期内
     */
    public static Money remaining(Money periodAmount, Instant periodStart, Instant periodEnd, Instant now) {
        Objects.requireNonNull(periodAmount, "账期金额不能为空");
        Objects.requireNonNull(periodStart, "账期开始时间不能为空");
        Objects.requireNonNull(periodEnd, "账期结束时间不能为空");
        Objects.requireNonNull(now, "折算时刻不能为空");
        if (!periodEnd.isAfter(periodStart)) {
            throw new IllegalArgumentException("账期结束时间必须晚于开始时间");
        }
        if (now.isBefore(periodStart)) {
            throw new IllegalArgumentException("折算时刻必须落在账期内: " + now);
        }
        long total = Duration.between(periodStart, periodEnd).getSeconds();
        if (total <= 0) {
            // 不足一秒的账期没有折算意义，直接按整期计
            return periodAmount;
        }
        long remaining = Duration.between(now, periodEnd).getSeconds();
        if (remaining <= 0) {
            return Money.ofMinor(0, periodAmount.currency());
        }
        if (remaining >= total) {
            return periodAmount;
        }
        long scaled = Math.addExact(Math.multiplyExact(periodAmount.minorUnits(), remaining), total / 2);
        return Money.ofMinor(scaled / total, periodAmount.currency());
    }

    /**
     * 降级退款：旧价折算额 - 新价折算额，负数按 0 处理（ADR 0054）。
     * <p>
     * 与 {@link #upgradeDelta} 共用同一套折算，保证同一时刻升级再降级的金额能对回去。
     */
    public static Money downgradeRefund(
            Money currentAmount, Money newAmount, Instant periodStart, Instant periodEnd, Instant now) {
        if (!currentAmount.currency().equals(newAmount.currency())) {
            throw new IllegalArgumentException("币种不一致: " + currentAmount.currency() + " vs " + newAmount.currency());
        }
        Money current = remaining(currentAmount, periodStart, periodEnd, now);
        Money next = remaining(newAmount, periodStart, periodEnd, now);
        if (current.minorUnits() <= next.minorUnits()) {
            return Money.ofMinor(0, currentAmount.currency());
        }
        return Money.ofMinor(current.minorUnits() - next.minorUnits(), currentAmount.currency());
    }

    /**
     * 升级补差：新价折算额 - 旧价折算额，负数按 0 处理（本 ADR 不做降级退款）。
     */
    public static Money upgradeDelta(
            Money currentAmount, Money newAmount, Instant periodStart, Instant periodEnd, Instant now) {
        if (!currentAmount.currency().equals(newAmount.currency())) {
            throw new IllegalArgumentException("币种不一致: " + currentAmount.currency() + " vs " + newAmount.currency());
        }
        Money current = remaining(currentAmount, periodStart, periodEnd, now);
        Money next = remaining(newAmount, periodStart, periodEnd, now);
        if (next.minorUnits() <= current.minorUnits()) {
            return Money.ofMinor(0, currentAmount.currency());
        }
        return Money.ofMinor(next.minorUnits() - current.minorUnits(), currentAmount.currency());
    }
}
