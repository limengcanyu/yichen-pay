package io.github.rock.yichen.pay.core.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.core.payment.IllegalStateTransitionException;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PaymentMethodTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    @DisplayName("绑定后状态为 ACTIVE，版本号为 0")
    void createsActiveMethod() {
        PaymentMethod method = newMethod();

        assertEquals("PM-1", method.id());
        assertEquals("SUB-1", method.subscriptionId());
        assertEquals("fake", method.provider());
        assertEquals("tok_visa", method.token());
        assertEquals("visa", method.brand());
        assertEquals("4242", method.last4());
        assertEquals(12, method.expMonth());
        assertEquals(2030, method.expYear());
        assertEquals(PaymentMethodStatus.ACTIVE, method.status());
        assertEquals(NOW, method.createdAt());
        assertEquals(0, method.version());
        assertTrue(method.isActive());
    }

    @Test
    @DisplayName("token 为空时拒绝绑定")
    void rejectsBlankToken() {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> PaymentMethod.create("PM-1", "SUB-1", "fake", " ", null, null, null, null, NOW));

        assertEquals("支付方式 token不能为空", ex.getMessage());
    }

    @Test
    @DisplayName("后四位不是 4 位数字时拒绝绑定")
    void rejectsInvalidLast4() {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> PaymentMethod.create("PM-1", "SUB-1", "fake", "tok_visa", "visa", "42a2", null, null, NOW));

        assertEquals("卡号后四位必须是 4 位数字", ex.getMessage());
    }

    @Test
    @DisplayName("有效期月份越界时拒绝绑定")
    void rejectsInvalidExpMonth() {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> PaymentMethod.create("PM-1", "SUB-1", "fake", "tok_visa", null, "4242", 13, 2030, NOW));

        assertEquals("有效期月份必须在 1-12 之间", ex.getMessage());
    }

    @Test
    @DisplayName("吊销后状态为 REVOKED，非法再次吊销")
    void revokesOnce() {
        PaymentMethod method = newMethod();

        method.revoke(NOW.plusSeconds(60));

        assertEquals(PaymentMethodStatus.REVOKED, method.status());
        assertEquals(NOW.plusSeconds(60), method.updatedAt());
        assertThrows(IllegalStateTransitionException.class, () -> method.revoke(NOW.plusSeconds(120)));
    }

    @Test
    @DisplayName("从持久化恢复时保留状态与版本号")
    void restoresPersistedState() {
        PaymentMethod method = PaymentMethod.restore(
                "PM-1",
                "SUB-1",
                "fake",
                "tok_visa",
                null,
                null,
                null,
                null,
                PaymentMethodStatus.REVOKED,
                NOW,
                NOW.plusSeconds(60),
                3);

        assertEquals(PaymentMethodStatus.REVOKED, method.status());
        assertNull(method.brand());
        assertEquals(3, method.version());
        assertTrue(!method.isActive());
    }

    private PaymentMethod newMethod() {
        return PaymentMethod.create("PM-1", "SUB-1", "fake", "tok_visa", "visa", "4242", 12, 2030, NOW);
    }
}
