package io.github.rock.yichen.pay.core.money;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Currency;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MoneyTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final Currency USD = Currency.getInstance("USD");

    @Test
    @DisplayName("同币种加减运算结果正确")
    void addsAndSubtracts() {
        Money total = Money.ofMinor(1_000, CNY)
                .plus(Money.ofMinor(250, CNY))
                .minus(Money.ofMinor(130, CNY));

        assertEquals(Money.ofMinor(1_120, CNY), total);
    }

    @Test
    @DisplayName("金额不能为负")
    void rejectsNegativeAmount() {
        assertThrows(IllegalArgumentException.class, () -> Money.ofMinor(-1, CNY));
    }

    @Test
    @DisplayName("跨币种运算直接失败")
    void rejectsCurrencyMismatch() {
        assertThrows(IllegalArgumentException.class,
                () -> Money.ofMinor(100, CNY).plus(Money.ofMinor(100, USD)));
    }

    @Test
    @DisplayName("溢出不会静默回绕")
    void failsOnOverflow() {
        assertThrows(ArithmeticException.class,
                () -> Money.ofMinor(Long.MAX_VALUE, CNY).plus(Money.ofMinor(1, CNY)));
    }
}
