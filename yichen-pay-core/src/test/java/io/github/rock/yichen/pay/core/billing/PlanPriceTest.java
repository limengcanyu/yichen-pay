package io.github.rock.yichen.pay.core.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.IllegalStateTransitionException;
import java.time.Instant;
import java.util.Currency;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 价目版本（ADR 0046）：版本号与金额校验、在售到退役的单向迁移。 */
class PlanPriceTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final Instant NOW = Instant.parse("2026-12-18T00:00:00Z");

    @Test
    @DisplayName("新建价目处于 ACTIVE 且没有退役时间")
    void createsActivePrice() {
        PlanPrice price = newPrice();

        assertEquals(PlanPriceStatus.ACTIVE, price.status());
        assertTrue(price.isActive());
        assertNull(price.retiredAt());
        assertEquals(1, price.versionNo());
        assertEquals("PLAN-1", price.planId());
        assertEquals(NOW, price.effectiveFrom());
    }

    @Test
    @DisplayName("退役后在售价变为 RETIRED 并记录退役时间")
    void retiresActivePrice() {
        PlanPrice price = newPrice();
        Instant retiredAt = NOW.plusSeconds(3600);

        price.retire(retiredAt);

        assertEquals(PlanPriceStatus.RETIRED, price.status());
        assertFalse(price.isActive());
        assertEquals(retiredAt, price.retiredAt());
    }

    @Test
    @DisplayName("已退役的价目不能再次退役")
    void rejectsRetireTwice() {
        PlanPrice price = newPrice();
        price.retire(NOW.plusSeconds(1));

        assertThrows(IllegalStateTransitionException.class, () -> price.retire(NOW.plusSeconds(2)));
    }

    @Test
    @DisplayName("金额非正数与版本号小于 1 都构造失败")
    void rejectsInvalidNumbers() {
        assertThrows(
                IllegalArgumentException.class,
                () -> PlanPrice.create("PRC-1", "PLAN-1", 1, Money.ofMinor(0, CNY), NOW, NOW));
        assertThrows(
                IllegalArgumentException.class,
                () -> PlanPrice.create("PRC-1", "PLAN-1", 0, Money.ofMinor(100, CNY), NOW, NOW));
    }

    @Test
    @DisplayName("从持久化恢复保留状态与退役时间")
    void restoresRetiredState() {
        Instant retiredAt = NOW.plusSeconds(60);

        PlanPrice price = PlanPrice.restore(
                "PRC-2", "PLAN-1", 2, Money.ofMinor(29900, CNY), NOW, PlanPriceStatus.RETIRED, retiredAt, NOW);

        assertEquals(2, price.versionNo());
        assertEquals(29900, price.amount().minorUnits());
        assertEquals(PlanPriceStatus.RETIRED, price.status());
        assertEquals(retiredAt, price.retiredAt());
    }

    private static PlanPrice newPrice() {
        return PlanPrice.create("PRC-1", "PLAN-1", 1, Money.ofMinor(9900, CNY), NOW, NOW);
    }
}
