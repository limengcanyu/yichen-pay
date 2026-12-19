package io.github.rock.yichen.pay.core.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BillingPeriodTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private static Instant at(int month, int day) {
        return LocalDateTime.of(2026, month, day, 10, 30).atZone(SHANGHAI).toInstant();
    }

    @Test
    @DisplayName("天数账期按等长天数推进，不受月份长度影响")
    void advancesFixedDays() {
        BillingPeriod period = BillingPeriod.days(30);

        assertEquals(at(2, 15), period.nextEnd(at(1, 16), SHANGHAI));
        assertEquals("30 天", period.describe());
    }

    @Test
    @DisplayName("自然月账期按月末钳制：1/31 加一个月落在 2/28")
    void clampsToMonthEnd() {
        BillingPeriod period = BillingPeriod.months(1);

        assertEquals(at(2, 28), period.nextEnd(at(1, 31), SHANGHAI));
        assertEquals("1 个月", period.describe());
    }

    @Test
    @DisplayName("锚定日让钳制过的账期回到原始日号：2/28 加一个月回到 3/31")
    void keepsAnchorDayAcrossShortMonths() {
        BillingPeriod period = BillingPeriod.months(1);

        assertEquals(at(3, 31), period.nextEnd(at(2, 28), 31, SHANGHAI));
    }

    @Test
    @DisplayName("闰年 2 月钳制到 29 号")
    void clampsToLeapDay() {
        BillingPeriod period = BillingPeriod.months(1);

        assertEquals(
                Instant.parse("2028-02-29T02:30:00Z"), period.nextEnd(Instant.parse("2028-01-31T02:30:00Z"), SHANGHAI));
    }

    @Test
    @DisplayName("多个月账期跨年推进")
    void advancesMultipleMonthsAcrossYear() {
        BillingPeriod period = BillingPeriod.months(3);

        assertEquals(at(4, 30), period.nextEnd(at(1, 31), 31, SHANGHAI));
    }

    @Test
    @DisplayName("账期长度非正或超上限时拒绝构造")
    void rejectsInvalidLength() {
        assertThrows(IllegalArgumentException.class, () -> BillingPeriod.days(0));
        assertThrows(IllegalArgumentException.class, () -> BillingPeriod.months(-1));
        assertThrows(IllegalArgumentException.class, () -> BillingPeriod.months(121));
    }

    @Test
    @DisplayName("未知单位不能解析，空值返回空 Optional")
    void rejectsUnknownUnit() {
        assertThrows(IllegalArgumentException.class, () -> BillingPeriod.of("WEEK", 1));
        assertEquals(java.util.Optional.empty(), BillingPeriod.fromNullable(null, 1));
        assertEquals(java.util.Optional.empty(), BillingPeriod.fromNullable("MONTH", null));
        assertEquals(java.util.Optional.of(BillingPeriod.months(1)), BillingPeriod.fromNullable("month", 1));
    }
}
