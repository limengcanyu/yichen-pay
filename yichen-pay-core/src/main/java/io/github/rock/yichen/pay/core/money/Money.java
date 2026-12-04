package io.github.rock.yichen.pay.core.money;

import java.util.Currency;
import java.util.Objects;

/**
 * 金额值对象。以最小货币单位（如分）的整数存储，禁止浮点。
 */
public record Money(long minorUnits, Currency currency) {

    public Money {
        Objects.requireNonNull(currency, "币种不能为空");
        if (minorUnits < 0) {
            throw new IllegalArgumentException("金额不能为负: " + minorUnits);
        }
    }

    public static Money ofMinor(long minorUnits, Currency currency) {
        return new Money(minorUnits, currency);
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        return new Money(Math.addExact(minorUnits, other.minorUnits), currency);
    }

    public Money minus(Money other) {
        requireSameCurrency(other);
        return new Money(Math.subtractExact(minorUnits, other.minorUnits), currency);
    }

    public boolean isZero() {
        return minorUnits == 0;
    }

    public boolean isLessThan(Money other) {
        requireSameCurrency(other);
        return minorUnits < other.minorUnits;
    }

    private void requireSameCurrency(Money other) {
        Objects.requireNonNull(other, "other");
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException("币种不一致: " + currency + " vs " + other.currency);
        }
    }
}
