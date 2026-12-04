package io.github.rock.yichen.pay.core.billing;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.IllegalStateTransitionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Currency;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SubscriptionTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final Instant NOW = Instant.parse("2026-12-04T00:00:00Z");
    private static final Instant PERIOD_START = NOW;
    private static final Instant PERIOD_END = NOW.plus(Duration.ofDays(30));
    private static final Instant TRIAL_END = NOW.plus(Duration.ofDays(7));

    @Test
    @DisplayName("新建订阅处于 TRIALING，未登记到期取消")
    void createsInTrialingState() {
        Subscription subscription = newSubscription();

        assertEquals(SubscriptionStatus.TRIALING, subscription.status());
        assertFalse(subscription.isCancelAtPeriodEnd());
        assertEquals(TRIAL_END, subscription.trialEnd());
        assertEquals(Money.ofMinor(9_900, CNY), subscription.amount());
    }

    @Test
    @DisplayName("试用结束扣款成功后进入 ACTIVE")
    void activatesAfterTrial() {
        Subscription subscription = newSubscription();

        subscription.activate(TRIAL_END);

        assertEquals(SubscriptionStatus.ACTIVE, subscription.status());
        assertEquals(TRIAL_END, subscription.updatedAt());
    }

    @Test
    @DisplayName("逾期后重试扣款成功可恢复 ACTIVE")
    void recoversFromPastDue() {
        Subscription subscription = newSubscription();
        subscription.activate(TRIAL_END);

        subscription.markPastDue(PERIOD_END);
        assertEquals(SubscriptionStatus.PAST_DUE, subscription.status());

        subscription.activate(PERIOD_END);
        assertEquals(SubscriptionStatus.ACTIVE, subscription.status());
    }

    @Test
    @DisplayName("ACTIVE 取消登记为到期取消，推进账期时转为 CANCELED")
    void activeCancellationTakesEffectAtPeriodEnd() {
        Subscription subscription = activeSubscription();

        subscription.cancel(PERIOD_END);

        assertEquals(SubscriptionStatus.ACTIVE, subscription.status());
        assertTrue(subscription.isCancelAtPeriodEnd());

        Instant nextStart = PERIOD_END;
        Instant nextEnd = nextStart.plus(Duration.ofDays(30));
        subscription.advancePeriod(nextStart, nextEnd, nextStart);

        assertEquals(SubscriptionStatus.CANCELED, subscription.status());
        assertTrue(subscription.status().isTerminal());
    }

    @Test
    @DisplayName("未到期取消的订阅在推进账期时顺延账期")
    void advancesPeriodWhenNotCanceling() {
        Subscription subscription = activeSubscription();

        Instant nextStart = PERIOD_END;
        Instant nextEnd = nextStart.plus(Duration.ofDays(30));
        subscription.advancePeriod(nextStart, nextEnd, nextStart);

        assertEquals(SubscriptionStatus.ACTIVE, subscription.status());
        assertEquals(nextStart, subscription.currentPeriodStart());
        assertEquals(nextEnd, subscription.currentPeriodEnd());
    }

    @Test
    @DisplayName("试用期内取消立即进入 CANCELED")
    void trialCancellationIsImmediate() {
        Subscription subscription = newSubscription();

        subscription.cancel(NOW.plus(Duration.ofDays(1)));

        assertEquals(SubscriptionStatus.CANCELED, subscription.status());
        assertTrue(subscription.status().isTerminal());
    }

    @Test
    @DisplayName("TRIALING 不能直接迁移到 PAST_DUE")
    void rejectsIllegalTransition() {
        Subscription subscription = newSubscription();

        assertThrows(IllegalStateTransitionException.class, () -> subscription.markPastDue(NOW));
        assertEquals(SubscriptionStatus.TRIALING, subscription.status());
    }

    @Test
    @DisplayName("订阅金额必须大于 0")
    void rejectsNonPositiveAmount() {
        assertThrows(IllegalArgumentException.class, () -> Subscription.create(
                "SUB-1", "C-1", "PRO", Money.ofMinor(0, CNY), PERIOD_START, PERIOD_END, TRIAL_END, NOW));
    }

    @Test
    @DisplayName("账期结束时间必须晚于开始时间")
    void rejectsInvalidPeriod() {
        assertThrows(IllegalArgumentException.class, () -> Subscription.create(
                "SUB-1", "C-1", "PRO", Money.ofMinor(9_900, CNY), PERIOD_START, PERIOD_START, TRIAL_END, NOW));
    }

    @Test
    @DisplayName("试用结束时间必须晚于创建时间")
    void rejectsTrialEndNotAfterCreation() {
        assertThrows(IllegalArgumentException.class, () -> Subscription.create(
                "SUB-1", "C-1", "PRO", Money.ofMinor(9_900, CNY), PERIOD_START, PERIOD_END, NOW, NOW));
    }

    private Subscription newSubscription() {
        return Subscription.create("SUB-1", "C-1", "PRO", Money.ofMinor(9_900, CNY),
                PERIOD_START, PERIOD_END, TRIAL_END, NOW);
    }

    private Subscription activeSubscription() {
        Subscription subscription = newSubscription();
        subscription.activate(TRIAL_END);
        return subscription;
    }
}
