package io.github.rock.yichen.pay.core.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.rock.yichen.pay.core.money.Money;
import java.time.Duration;
import java.time.Instant;
import java.util.Currency;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BillingProrationTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final Instant START = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant END = START.plus(Duration.ofDays(30));

    @Test
    @DisplayName("账期起点折算等于整期金额，账期终点折算为 0")
    void remainingAtBoundaries() {
        assertEquals(
                Money.ofMinor(30_000, CNY), BillingProration.remaining(Money.ofMinor(30_000, CNY), START, END, START));
        assertEquals(Money.ofMinor(0, CNY), BillingProration.remaining(Money.ofMinor(30_000, CNY), START, END, END));
    }

    @Test
    @DisplayName("剩余一半时间折算为一半金额")
    void remainingHalfPeriod() {
        Instant half = START.plus(Duration.ofDays(15));
        assertEquals(
                Money.ofMinor(15_000, CNY), BillingProration.remaining(Money.ofMinor(30_000, CNY), START, END, half));
    }

    @Test
    @DisplayName("折算结果按分四舍五入，不出现小数")
    void roundsToMinorUnit() {
        // 30 天 = 2592000 秒，剩余 1 秒，1000 分 → 0 分（0.0004 分）
        assertEquals(
                Money.ofMinor(0, CNY),
                BillingProration.remaining(Money.ofMinor(1_000, CNY), START, END, END.minus(Duration.ofSeconds(1))));
        // 剩余 10 天，1000 分 → 333.33 分 → 333 分
        assertEquals(
                Money.ofMinor(333, CNY),
                BillingProration.remaining(Money.ofMinor(1_000, CNY), START, END, START.plus(Duration.ofDays(20))));
    }

    @Test
    @DisplayName("折算时刻早于账期起点被拒绝")
    void rejectsInstantBeforePeriodStart() {
        assertThrows(
                IllegalArgumentException.class,
                () -> BillingProration.remaining(
                        Money.ofMinor(1_000, CNY), START, END, START.minus(Duration.ofSeconds(1))));
    }

    @Test
    @DisplayName("降级退款是旧价剩余减新价剩余")
    void downgradeRefundSubtractsBothSides() {
        Instant half = START.plus(Duration.ofDays(15));

        assertEquals(
                Money.ofMinor(5_000, CNY),
                BillingProration.downgradeRefund(
                        Money.ofMinor(19_900, CNY), Money.ofMinor(9_900, CNY), START, END, half));
    }

    @Test
    @DisplayName("降级退款不为负，账期末尾为 0")
    void downgradeRefundNeverNegative() {
        Instant half = START.plus(Duration.ofDays(15));

        assertEquals(
                Money.ofMinor(0, CNY),
                BillingProration.downgradeRefund(
                        Money.ofMinor(9_900, CNY), Money.ofMinor(19_900, CNY), START, END, half));
        assertEquals(
                Money.ofMinor(0, CNY),
                BillingProration.downgradeRefund(
                        Money.ofMinor(19_900, CNY), Money.ofMinor(9_900, CNY), START, END, END));
    }

    @Test
    @DisplayName("升级补差是两侧折算额之差")
    void upgradeDeltaSubtractsBothSides() {
        Instant half = START.plus(Duration.ofDays(15));
        // 旧 9900 → 4950，新 19900 → 9950，补差 5000
        assertEquals(
                Money.ofMinor(5_000, CNY),
                BillingProration.upgradeDelta(Money.ofMinor(9_900, CNY), Money.ofMinor(19_900, CNY), START, END, half));
    }

    @Test
    @DisplayName("新价不高于旧价时补差为 0，币种不一致被拒绝")
    void upgradeDeltaNeverNegative() {
        Instant half = START.plus(Duration.ofDays(15));
        assertEquals(
                Money.ofMinor(0, CNY),
                BillingProration.upgradeDelta(Money.ofMinor(19_900, CNY), Money.ofMinor(9_900, CNY), START, END, half));
        assertThrows(
                IllegalArgumentException.class,
                () -> BillingProration.upgradeDelta(
                        Money.ofMinor(9_900, CNY),
                        Money.ofMinor(19_900, Currency.getInstance("USD")),
                        START,
                        END,
                        half));
    }
}
