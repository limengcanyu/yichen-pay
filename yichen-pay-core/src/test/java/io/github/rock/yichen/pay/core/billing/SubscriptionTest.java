package io.github.rock.yichen.pay.core.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.IllegalStateTransitionException;
import java.time.Duration;
import java.time.Instant;
import java.util.Currency;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
    @DisplayName("试用到期可由 TRIALING 直接转入 PAST_DUE")
    void allowsTrialExpiredToPastDue() {
        Subscription subscription = newSubscription();

        subscription.markPastDue(NOW);

        assertEquals(SubscriptionStatus.PAST_DUE, subscription.status());
    }

    @Test
    @DisplayName("CANCELED 是终态，不能再转 PAST_DUE")
    void rejectsIllegalTransition() {
        Subscription subscription = newSubscription();
        subscription.cancel(NOW);

        assertThrows(IllegalStateTransitionException.class, () -> subscription.markPastDue(NOW));
        assertEquals(SubscriptionStatus.CANCELED, subscription.status());
    }

    @Test
    @DisplayName("订阅金额必须大于 0")
    void rejectsNonPositiveAmount() {
        assertThrows(
                IllegalArgumentException.class,
                () -> Subscription.create(
                        "SUB-1", "C-1", "PRO", Money.ofMinor(0, CNY), PERIOD_START, PERIOD_END, TRIAL_END, NOW));
    }

    @Test
    @DisplayName("账期结束时间必须晚于开始时间")
    void rejectsInvalidPeriod() {
        assertThrows(
                IllegalArgumentException.class,
                () -> Subscription.create(
                        "SUB-1", "C-1", "PRO", Money.ofMinor(9_900, CNY), PERIOD_START, PERIOD_START, TRIAL_END, NOW));
    }

    @Test
    @DisplayName("试用结束时间必须晚于创建时间")
    void rejectsTrialEndNotAfterCreation() {
        assertThrows(
                IllegalArgumentException.class,
                () -> Subscription.create(
                        "SUB-1", "C-1", "PRO", Money.ofMinor(9_900, CNY), PERIOD_START, PERIOD_END, NOW, NOW));
    }

    @Test
    @DisplayName("逾期状态取消立即进入 CANCELED")
    void pastDueCancellationIsImmediate() {
        Subscription subscription = activeSubscription();
        subscription.markPastDue(PERIOD_END);

        subscription.cancel(PERIOD_END);

        assertEquals(SubscriptionStatus.CANCELED, subscription.status());
    }

    @Test
    @DisplayName("终态 CANCELED 拒绝任何后续迁移")
    void canceledRejectsFurtherTransitions() {
        Subscription subscription = newSubscription();
        subscription.cancel(NOW);

        assertThrows(IllegalStateTransitionException.class, () -> subscription.activate(NOW));
        assertThrows(IllegalStateTransitionException.class, () -> subscription.markPastDue(NOW));
        assertThrows(IllegalStateTransitionException.class, () -> subscription.cancel(NOW));
    }

    @Test
    @DisplayName("未激活的订阅不能推进账期")
    void rejectsAdvancePeriodBeforeActive() {
        Subscription subscription = newSubscription();
        Instant next = PERIOD_END;

        assertThrows(
                IllegalStateException.class,
                () -> subscription.advancePeriod(next, next.plus(Duration.ofDays(30)), next));

        subscription.activate(TRIAL_END);
        subscription.markPastDue(PERIOD_END);
        assertThrows(
                IllegalStateException.class,
                () -> subscription.advancePeriod(next, next.plus(Duration.ofDays(30)), next));
    }

    @Test
    @DisplayName("新账期非法时拒绝推进且保留原账期")
    void rejectsInvalidNextPeriod() {
        Subscription subscription = activeSubscription();
        Instant next = PERIOD_END;

        assertThrows(IllegalArgumentException.class, () -> subscription.advancePeriod(next, next, next));

        assertEquals(PERIOD_START, subscription.currentPeriodStart());
        assertEquals(PERIOD_END, subscription.currentPeriodEnd());
    }

    @Test
    @DisplayName("到期取消后推进账期不更新账期")
    void scheduledCancellationKeepsPeriod() {
        Subscription subscription = activeSubscription();
        subscription.cancel(PERIOD_END);

        Instant next = PERIOD_END;
        subscription.advancePeriod(next, next.plus(Duration.ofDays(30)), next);

        assertEquals(SubscriptionStatus.CANCELED, subscription.status());
        assertEquals(PERIOD_START, subscription.currentPeriodStart());
        assertEquals(PERIOD_END, subscription.currentPeriodEnd());
    }

    @Test
    @DisplayName("ACTIVE 重复取消保持幂等")
    void repeatedActiveCancellationIsIdempotent() {
        Subscription subscription = activeSubscription();

        subscription.cancel(PERIOD_END);
        subscription.cancel(PERIOD_END);

        assertEquals(SubscriptionStatus.ACTIVE, subscription.status());
        assertTrue(subscription.isCancelAtPeriodEnd());
    }

    @Test
    @DisplayName("订阅标识不能为空")
    void rejectsBlankIdentifiers() {
        Money amount = Money.ofMinor(9_900, CNY);

        assertThrows(
                IllegalArgumentException.class,
                () -> Subscription.create(" ", "C-1", "PRO", amount, PERIOD_START, PERIOD_END, TRIAL_END, NOW));
        assertThrows(
                IllegalArgumentException.class,
                () -> Subscription.create("SUB-1", " ", "PRO", amount, PERIOD_START, PERIOD_END, TRIAL_END, NOW));
        assertThrows(
                IllegalArgumentException.class,
                () -> Subscription.create("SUB-1", "C-1", " ", amount, PERIOD_START, PERIOD_END, TRIAL_END, NOW));
    }

    @Test
    @DisplayName("迁移价目只换金额快照，不刷新 updatedAt")
    void repricesWithoutTouchingUpdatedAt() {
        Subscription subscription = activeSubscription();
        Instant before = subscription.updatedAt();
        long version = subscription.version();

        subscription.reprice(Money.ofMinor(19_900, CNY));

        assertEquals(Money.ofMinor(19_900, CNY), subscription.amount());
        // updatedAt 被逾期收口当作「进入逾期时间」（ADR 0039），改价不能动它（ADR 0047）
        assertEquals(before, subscription.updatedAt());
        assertEquals(version, subscription.version());
        assertEquals(SubscriptionStatus.ACTIVE, subscription.status());
    }

    @Test
    @DisplayName("试用中的订阅也可以迁移价目")
    void repricesTrialingSubscription() {
        Subscription subscription = newSubscription();

        subscription.reprice(Money.ofMinor(19_900, CNY));

        assertEquals(Money.ofMinor(19_900, CNY), subscription.amount());
        assertEquals(SubscriptionStatus.TRIALING, subscription.status());
    }

    @Test
    @DisplayName("逾期与已取消的订阅不能迁移价目")
    void rejectsRepriceInClosedStates() {
        Subscription pastDue = activeSubscription();
        pastDue.markPastDue(PERIOD_END);
        assertThrows(IllegalStateException.class, () -> pastDue.reprice(Money.ofMinor(19_900, CNY)));

        Subscription canceled = newSubscription();
        canceled.cancel(NOW);
        assertEquals(SubscriptionStatus.CANCELED, canceled.status());
        assertThrows(IllegalStateException.class, () -> canceled.reprice(Money.ofMinor(19_900, CNY)));
    }

    @Test
    @DisplayName("迁移价目不能改币种，也不能改成零")
    void rejectsInvalidRepriceAmount() {
        Subscription subscription = activeSubscription();

        assertThrows(
                IllegalArgumentException.class,
                () -> subscription.reprice(Money.ofMinor(19_900, Currency.getInstance("USD"))));
        assertThrows(IllegalArgumentException.class, () -> subscription.reprice(Money.ofMinor(0, CNY)));
        assertEquals(Money.ofMinor(9_900, CNY), subscription.amount());
    }

    @Test
    @DisplayName("试用期内换套餐立即生效并清空待生效变更")
    void changesPlanImmediatelyWhileTrialing() {
        Subscription subscription = newSubscription();

        subscription.changePlanNow("TEAM", Money.ofMinor(19_900, CNY), "PRC-2", NOW);

        assertEquals("TEAM", subscription.planCode());
        assertEquals(Money.ofMinor(19_900, CNY), subscription.amount());
        assertEquals("PRC-2", subscription.planPriceId());
        assertFalse(subscription.hasPendingPlanChange());
        assertEquals(SubscriptionStatus.TRIALING, subscription.status());
    }

    @Test
    @DisplayName("正常计费中换套餐登记到下一账期，推进时切换并按新金额出账")
    void schedulesPlanChangeUntilNextPeriod() {
        Subscription subscription = activeSubscription();

        subscription.schedulePlanChange("TEAM", Money.ofMinor(19_900, CNY), "PRC-2", NOW);

        assertEquals("PRO", subscription.planCode());
        assertEquals(Money.ofMinor(9_900, CNY), subscription.amount());
        assertTrue(subscription.hasPendingPlanChange());
        assertEquals("TEAM", subscription.pendingPlanCode());

        Instant nextStart = PERIOD_END;
        Instant nextEnd = PERIOD_END.plus(Duration.ofDays(30));
        subscription.advancePeriod(nextStart, nextEnd, PERIOD_END);

        assertEquals("TEAM", subscription.planCode());
        assertEquals(Money.ofMinor(19_900, CNY), subscription.amount());
        assertEquals("PRC-2", subscription.planPriceId());
        assertFalse(subscription.hasPendingPlanChange());
        assertEquals(nextStart, subscription.currentPeriodStart());
    }

    @Test
    @DisplayName("换到相同套餐与金额被拒绝，撤销登记清空待生效变更")
    void rejectsSamePlanAndCancelsPending() {
        Subscription subscription = activeSubscription();
        assertThrows(
                IllegalArgumentException.class,
                () -> subscription.schedulePlanChange("PRO", Money.ofMinor(9_900, CNY), null, NOW));

        subscription.schedulePlanChange("TEAM", Money.ofMinor(19_900, CNY), null, NOW);
        subscription.cancelPendingPlanChange(NOW);

        assertFalse(subscription.hasPendingPlanChange());
        assertEquals("PRO", subscription.planCode());
    }

    @Test
    @DisplayName("到期取消时清空未生效的换套餐登记")
    void clearsPendingPlanChangeOnCancel() {
        Subscription subscription = activeSubscription();
        subscription.schedulePlanChange("TEAM", Money.ofMinor(19_900, CNY), null, NOW);

        subscription.cancel(NOW);

        assertTrue(subscription.isCancelAtPeriodEnd());
        assertFalse(subscription.hasPendingPlanChange());
    }

    @Test
    @DisplayName("撤销待生效换套餐只清空登记，不动金额与账期")
    void cancelsPendingPlanChange() {
        Subscription subscription = activeSubscription();
        subscription.schedulePlanChange("TEAM", Money.ofMinor(19_900, CNY), "PRC-2", NOW);

        subscription.cancelPendingPlanChange(NOW.plusSeconds(60));

        assertFalse(subscription.hasPendingPlanChange());
        assertEquals("PRO", subscription.planCode());
        assertEquals(Money.ofMinor(9_900, CNY), subscription.amount());
        assertEquals(PERIOD_END, subscription.currentPeriodEnd());
        assertEquals(NOW.plusSeconds(60), subscription.updatedAt());
    }

    @Test
    @DisplayName("没有待生效登记时撤销是空操作，不刷新 updatedAt")
    void cancelWithoutPendingIsNoop() {
        Subscription subscription = activeSubscription();
        Instant before = subscription.updatedAt();

        subscription.cancelPendingPlanChange(NOW.plusSeconds(60));

        assertFalse(subscription.hasPendingPlanChange());
        assertEquals(before, subscription.updatedAt());
    }

    @Test
    @DisplayName("正常计费中升级立即替换金额并清空待生效登记")
    void upgradesPlanImmediately() {
        Subscription subscription = activeSubscription();
        subscription.schedulePlanChange("TEAM", Money.ofMinor(19_900, CNY), null, NOW);

        subscription.upgradePlanNow("ENTERPRISE", Money.ofMinor(29_900, CNY), "PRC-3", NOW);

        assertEquals("ENTERPRISE", subscription.planCode());
        assertEquals(Money.ofMinor(29_900, CNY), subscription.amount());
        assertEquals("PRC-3", subscription.planPriceId());
        assertFalse(subscription.hasPendingPlanChange());
        assertEquals(PERIOD_END, subscription.currentPeriodEnd());
    }

    @Test
    @DisplayName("升级必须是更高金额、且只在 ACTIVE 生效")
    void rejectsUpgradeForLowerAmountOrTrial() {
        Subscription active = activeSubscription();
        assertThrows(
                IllegalArgumentException.class,
                () -> active.upgradePlanNow("BASIC", Money.ofMinor(4_900, CNY), null, NOW));
        assertThrows(IllegalStateException.class, () -> newSubscription()
                .upgradePlanNow("TEAM", Money.ofMinor(19_900, CNY), null, NOW));
    }

    @Test
    @DisplayName("正常计费中降级立即替换金额并清空待生效登记")
    void downgradesPlanImmediately() {
        Subscription subscription = activeSubscription();
        subscription.schedulePlanChange("ENTERPRISE", Money.ofMinor(29_900, CNY), null, NOW);

        subscription.downgradePlanNow("BASIC", Money.ofMinor(4_900, CNY), "PRC-1", NOW);

        assertEquals("BASIC", subscription.planCode());
        assertEquals(Money.ofMinor(4_900, CNY), subscription.amount());
        assertEquals("PRC-1", subscription.planPriceId());
        assertFalse(subscription.hasPendingPlanChange());
        assertEquals(PERIOD_END, subscription.currentPeriodEnd());
    }

    @Test
    @DisplayName("降级必须是更低金额、且只在 ACTIVE 生效")
    void rejectsDowngradeForHigherAmountOrTrial() {
        Subscription active = activeSubscription();
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> active.downgradePlanNow("TEAM", Money.ofMinor(9_900, CNY), null, NOW));
        assertTrue(error.getMessage().contains("降级金额必须低于当前金额"));
        assertThrows(IllegalStateException.class, () -> newSubscription()
                .downgradePlanNow("BASIC", Money.ofMinor(4_900, CNY), null, NOW));
    }

    @Test
    @DisplayName("暂停冻结账期，恢复按暂停时长整体顺延（ADR 0057）")
    void pausesAndResumesWithShiftedPeriod() {
        Subscription subscription = activeSubscription();
        Instant pausedAt = PERIOD_START.plus(Duration.ofDays(10));
        subscription.pause(pausedAt);
        assertEquals(SubscriptionStatus.PAUSED, subscription.status());
        assertEquals(pausedAt, subscription.pausedAt());
        // 暂停本身不动账期
        assertEquals(PERIOD_START, subscription.currentPeriodStart());
        assertEquals(PERIOD_END, subscription.currentPeriodEnd());

        Instant resumedAt = pausedAt.plus(Duration.ofDays(5));
        subscription.resume(resumedAt);

        assertEquals(SubscriptionStatus.ACTIVE, subscription.status());
        assertEquals(null, subscription.pausedAt());
        assertEquals(PERIOD_START.plus(Duration.ofDays(5)), subscription.currentPeriodStart());
        assertEquals(PERIOD_END.plus(Duration.ofDays(5)), subscription.currentPeriodEnd());
        assertEquals(resumedAt, subscription.updatedAt());
    }

    @Test
    @DisplayName("暂停只允许 ACTIVE 且未登记到期取消，恢复只允许 PAUSED（ADR 0057）")
    void rejectsIllegalPauseAndResume() {
        // 试用中不能暂停
        assertThrows(
                IllegalStateTransitionException.class, () -> newSubscription().pause(NOW));

        // 已登记到期取消的订阅不能暂停
        Subscription cancelling = activeSubscription();
        cancelling.cancel(PERIOD_START);
        assertTrue(cancelling.isCancelAtPeriodEnd());
        assertThrows(IllegalStateTransitionException.class, () -> cancelling.pause(PERIOD_START));

        // 未暂停不能恢复
        assertThrows(IllegalStateTransitionException.class, () -> activeSubscription()
                .resume(PERIOD_START));

        // 逾期的恢复走扣款，不走 resume，账期不能被平移
        Subscription pastDue = activeSubscription();
        pastDue.markPastDue(PERIOD_START);
        assertThrows(IllegalStateTransitionException.class, () -> pastDue.resume(PERIOD_START));
        assertEquals(PERIOD_END, pastDue.currentPeriodEnd());

        // 暂停中可以直接取消（终态）
        Subscription paused = activeSubscription();
        paused.pause(PERIOD_START);
        paused.cancel(PERIOD_START);
        assertEquals(SubscriptionStatus.CANCELED, paused.status());
    }

    private Subscription newSubscription() {
        return Subscription.create(
                "SUB-1", "C-1", "PRO", Money.ofMinor(9_900, CNY), PERIOD_START, PERIOD_END, TRIAL_END, NOW);
    }

    private Subscription activeSubscription() {
        Subscription subscription = newSubscription();
        subscription.activate(TRIAL_END);
        return subscription;
    }
}
