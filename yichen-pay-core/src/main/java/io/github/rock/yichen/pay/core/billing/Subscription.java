package io.github.rock.yichen.pay.core.billing;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.IllegalStateTransitionException;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * 订阅聚合根。描述一段周期性计费关系，不负责实际扣款。
 * <p>
 * 所有状态变更必须经过状态机校验；ACTIVE 状态下的取消在账期结束时生效。
 */
public final class Subscription {

    /** 订阅号，平台内全局唯一。 */
    private final String id;
    /** 外部客户标识，用于聚合同一客户的订阅。 */
    private final String customerId;
    /** 套餐编码，决定计费规则与价格；换套餐时替换（ADR 0051）。 */
    private String planCode;
    /** 每期扣款金额；迁移到新价目会替换它（ADR 0047），其余状态变更不动。 */
    private Money amount;
    /** 试用结束时间，必须晚于创建时间。 */
    private final Instant trialEnd;
    /** 创建时间。 */
    private final Instant createdAt;
    /**
     * 建订阅时从套餐抄下的账期规则；为空表示按当前账期长度等长平移（ADR 0049 的向后兼容口径）。
     */
    private final BillingPeriod billingPeriod;
    /**
     * 自然月账期的锚定日（1–31），建订阅时取账期开始日的日号；为空表示非自然月或存量订阅。
     */
    private final Integer periodAnchorDay;

    /** 当前状态，只能通过状态机迁移。 */
    private SubscriptionStatus status;
    /** 当前账期开始时间（含）。 */
    private Instant currentPeriodStart;
    /** 当前账期结束时间（不含），推进账期时整体替换。 */
    private Instant currentPeriodEnd;
    /** 到期取消标记：ACTIVE 时取消不立即生效，待账期推进后转为 CANCELED。 */
    private boolean cancelAtPeriodEnd;
    /** 最近一次状态变更时间。 */
    private Instant updatedAt;
    /** 乐观锁版本号，持久化更新成功时递增。 */
    private long version;
    /** 当前金额来源的价目版本；换套餐后指向新套餐的在售价目，为空表示来源不可考（ADR 0046/0051）。 */
    private String planPriceId;
    /** 待生效的套餐编码：{@code ACTIVE} 换套餐在下一账期生效，为空表示没有待生效变更（ADR 0051）。 */
    private String pendingPlanCode;
    /** 待生效的每期金额。 */
    private Money pendingAmount;
    /** 待生效金额来源的价目版本。 */
    private String pendingPlanPriceId;
    /** 暂停起点，为空表示当前不在暂停中（ADR 0057）。 */
    private Instant pausedAt;

    private Subscription(
            String id,
            String customerId,
            String planCode,
            Money amount,
            Instant currentPeriodStart,
            Instant currentPeriodEnd,
            Instant trialEnd,
            Instant createdAt,
            BillingPeriod billingPeriod,
            Integer periodAnchorDay,
            String planPriceId) {
        this.id = requireText(id, "订阅号");
        this.customerId = requireText(customerId, "客户号");
        this.planCode = requireText(planCode, "套餐编码");
        this.amount = Objects.requireNonNull(amount, "金额不能为空");
        if (amount.isZero()) {
            throw new IllegalArgumentException("订阅金额必须大于 0");
        }
        this.currentPeriodStart = requirePeriodStart(currentPeriodStart, currentPeriodEnd);
        this.currentPeriodEnd = currentPeriodEnd;
        this.trialEnd = Objects.requireNonNull(trialEnd, "试用结束时间不能为空");
        this.createdAt = Objects.requireNonNull(createdAt, "创建时间不能为空");
        this.billingPeriod = billingPeriod;
        if (periodAnchorDay != null && (periodAnchorDay < 1 || periodAnchorDay > 31)) {
            throw new IllegalArgumentException("账期锚定日必须在 1–31 之间");
        }
        this.periodAnchorDay = periodAnchorDay;
        if (!trialEnd.isAfter(createdAt)) {
            throw new IllegalArgumentException("试用结束时间必须晚于创建时间");
        }
        this.planPriceId = planPriceId;
        this.status = SubscriptionStatus.TRIALING;
        this.updatedAt = createdAt;
    }

    public static Subscription create(
            String id,
            String customerId,
            String planCode,
            Money amount,
            Instant currentPeriodStart,
            Instant currentPeriodEnd,
            Instant trialEnd,
            Instant now) {
        return create(
                id, customerId, planCode, amount, currentPeriodStart, currentPeriodEnd, trialEnd, now, null, null);
    }

    /** 建订阅并记住账期规则，续费推进按该规则计算（ADR 0049）。 */
    public static Subscription create(
            String id,
            String customerId,
            String planCode,
            Money amount,
            Instant currentPeriodStart,
            Instant currentPeriodEnd,
            Instant trialEnd,
            Instant now,
            BillingPeriod billingPeriod) {
        return create(
                id,
                customerId,
                planCode,
                amount,
                currentPeriodStart,
                currentPeriodEnd,
                trialEnd,
                now,
                billingPeriod,
                null);
    }

    /**
     * 建订阅并记住账期规则与自然月锚定日（ADR 0049）。
     * <p>
     * 锚定日让 1/31 起的订阅在 2 月被钳制到 28/29 号后，3 月能回到 31 号。
     */
    public static Subscription create(
            String id,
            String customerId,
            String planCode,
            Money amount,
            Instant currentPeriodStart,
            Instant currentPeriodEnd,
            Instant trialEnd,
            Instant now,
            BillingPeriod billingPeriod,
            Integer periodAnchorDay) {
        return new Subscription(
                id,
                customerId,
                planCode,
                amount,
                currentPeriodStart,
                currentPeriodEnd,
                trialEnd,
                now,
                billingPeriod,
                periodAnchorDay,
                null);
    }

    /** 从持久化状态恢复，不再走构造期校验与初始状态。 */
    public static Subscription restore(
            String id,
            String customerId,
            String planCode,
            Money amount,
            Instant currentPeriodStart,
            Instant currentPeriodEnd,
            Instant trialEnd,
            Instant createdAt,
            SubscriptionStatus status,
            boolean cancelAtPeriodEnd,
            Instant updatedAt,
            long version) {
        return restore(
                id,
                customerId,
                planCode,
                amount,
                currentPeriodStart,
                currentPeriodEnd,
                trialEnd,
                createdAt,
                status,
                cancelAtPeriodEnd,
                updatedAt,
                version,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    /** 从持久化状态恢复，并带上账期规则快照。 */
    public static Subscription restore(
            String id,
            String customerId,
            String planCode,
            Money amount,
            Instant currentPeriodStart,
            Instant currentPeriodEnd,
            Instant trialEnd,
            Instant createdAt,
            SubscriptionStatus status,
            boolean cancelAtPeriodEnd,
            Instant updatedAt,
            long version,
            BillingPeriod billingPeriod) {
        return restore(
                id,
                customerId,
                planCode,
                amount,
                currentPeriodStart,
                currentPeriodEnd,
                trialEnd,
                createdAt,
                status,
                cancelAtPeriodEnd,
                updatedAt,
                version,
                billingPeriod,
                null,
                null,
                null,
                null,
                null);
    }

    /** 从持久化状态恢复，并带上账期规则与锚定日快照。 */
    public static Subscription restore(
            String id,
            String customerId,
            String planCode,
            Money amount,
            Instant currentPeriodStart,
            Instant currentPeriodEnd,
            Instant trialEnd,
            Instant createdAt,
            SubscriptionStatus status,
            boolean cancelAtPeriodEnd,
            Instant updatedAt,
            long version,
            BillingPeriod billingPeriod,
            Integer periodAnchorDay) {
        return restore(
                id,
                customerId,
                planCode,
                amount,
                currentPeriodStart,
                currentPeriodEnd,
                trialEnd,
                createdAt,
                status,
                cancelAtPeriodEnd,
                updatedAt,
                version,
                billingPeriod,
                periodAnchorDay,
                null,
                null,
                null,
                null);
    }

    /** 从持久化状态恢复，带上价目来源与待生效套餐变更（ADR 0051）。 */
    public static Subscription restore(
            String id,
            String customerId,
            String planCode,
            Money amount,
            Instant currentPeriodStart,
            Instant currentPeriodEnd,
            Instant trialEnd,
            Instant createdAt,
            SubscriptionStatus status,
            boolean cancelAtPeriodEnd,
            Instant updatedAt,
            long version,
            BillingPeriod billingPeriod,
            Integer periodAnchorDay,
            String planPriceId,
            String pendingPlanCode,
            Money pendingAmount,
            String pendingPlanPriceId) {
        return restore(
                id,
                customerId,
                planCode,
                amount,
                currentPeriodStart,
                currentPeriodEnd,
                trialEnd,
                createdAt,
                status,
                cancelAtPeriodEnd,
                updatedAt,
                version,
                billingPeriod,
                periodAnchorDay,
                planPriceId,
                pendingPlanCode,
                pendingAmount,
                pendingPlanPriceId,
                null);
    }

    /** 从持久化状态恢复，带上暂停起点（ADR 0057）。 */
    public static Subscription restore(
            String id,
            String customerId,
            String planCode,
            Money amount,
            Instant currentPeriodStart,
            Instant currentPeriodEnd,
            Instant trialEnd,
            Instant createdAt,
            SubscriptionStatus status,
            boolean cancelAtPeriodEnd,
            Instant updatedAt,
            long version,
            BillingPeriod billingPeriod,
            Integer periodAnchorDay,
            String planPriceId,
            String pendingPlanCode,
            Money pendingAmount,
            String pendingPlanPriceId,
            Instant pausedAt) {
        Subscription subscription = new Subscription(
                id,
                customerId,
                planCode,
                amount,
                currentPeriodStart,
                currentPeriodEnd,
                trialEnd,
                createdAt,
                billingPeriod,
                periodAnchorDay,
                planPriceId);
        subscription.status = Objects.requireNonNull(status, "订阅状态不能为空");
        subscription.cancelAtPeriodEnd = cancelAtPeriodEnd;
        subscription.updatedAt = Objects.requireNonNull(updatedAt, "更新时间不能为空");
        subscription.version = version;
        subscription.pendingPlanCode = pendingPlanCode;
        subscription.pendingAmount = pendingAmount;
        subscription.pendingPlanPriceId = pendingPlanPriceId;
        subscription.pausedAt = pausedAt;
        return subscription;
    }

    /** 试用结束扣款成功，或逾期重试扣款成功。 */
    public void activate(Instant now) {
        transitionTo(SubscriptionStatus.ACTIVE, now);
    }

    /** 当期扣款失败。 */
    public void markPastDue(Instant now) {
        transitionTo(SubscriptionStatus.PAST_DUE, now);
    }

    /**
     * 暂停：只允许正常的计费中订阅，账期冻结、不再出账，已出账单照常收款（ADR 0057）。
     * <p>
     * 已登记到期取消（{@code cancelAtPeriodEnd}）的订阅不允许暂停：「到期取消」与「暂停顺延」
     * 两个时间点会互相打架，先撤销取消再暂停。待生效的换套餐登记保留，恢复后仍在期末生效。
     */
    public void pause(Instant now) {
        Objects.requireNonNull(now, "变更时间不能为空");
        if (!status.canTransitionTo(SubscriptionStatus.PAUSED) || cancelAtPeriodEnd) {
            throw new IllegalStateTransitionException(id, status, SubscriptionStatus.PAUSED);
        }
        this.status = SubscriptionStatus.PAUSED;
        this.pausedAt = now;
        this.updatedAt = now;
    }

    /**
     * 恢复：按暂停时长整体顺延账期，不重开当期、不按天折算、不退款（ADR 0057）。
     * <p>
     * {@code PAST_DUE} 也能迁到 {@code ACTIVE}，但那是扣款恢复，不能借这个入口平移账期，
     * 所以这里显式要求当前是 {@code PAUSED}。
     */
    public void resume(Instant now) {
        Objects.requireNonNull(now, "变更时间不能为空");
        if (status != SubscriptionStatus.PAUSED || pausedAt == null) {
            throw new IllegalStateTransitionException(id, status, SubscriptionStatus.ACTIVE);
        }
        long shiftSeconds = Math.max(0, Duration.between(pausedAt, now).getSeconds());
        this.currentPeriodStart = currentPeriodStart.plusSeconds(shiftSeconds);
        this.currentPeriodEnd = currentPeriodEnd.plusSeconds(shiftSeconds);
        this.pausedAt = null;
        transitionTo(SubscriptionStatus.ACTIVE, now);
    }

    /**
     * 取消订阅。试用中或逾期状态立即取消；正常计费状态登记为到期取消。
     */
    public void cancel(Instant now) {
        Objects.requireNonNull(now, "变更时间不能为空");
        if (status == SubscriptionStatus.ACTIVE) {
            this.cancelAtPeriodEnd = true;
            clearPendingPlanChange();
            this.updatedAt = now;
            return;
        }
        transitionTo(SubscriptionStatus.CANCELED, now);
    }

    /**
     * 迁移到新价目：只替换每期金额快照，不动账期、状态与 {@code updatedAt}（ADR 0047）。
     * <p>
     * 只允许 {@code TRIALING} / {@code ACTIVE}：逾期客户催收优先，已取消无需续费；而且
     * {@code updatedAt} 被逾期收口任务当作「进入逾期时间」（ADR 0039），改这一行会重置宽限期。
     */
    public void reprice(Money amount) {
        Objects.requireNonNull(amount, "金额不能为空");
        if (amount.isZero()) {
            throw new IllegalArgumentException("订阅金额必须大于 0");
        }
        if (!amount.currency().equals(this.amount.currency())) {
            throw new IllegalArgumentException(
                    "订阅币种不可变更: " + this.amount.currency().getCurrencyCode());
        }
        if (status != SubscriptionStatus.TRIALING && status != SubscriptionStatus.ACTIVE) {
            throw new IllegalStateException("仅 TRIALING / ACTIVE 订阅可以迁移价目，当前: " + status);
        }
        this.amount = amount;
    }

    /**
     * 试用期内换套餐：立即替换套餐编码与每期金额，并清空待生效变更（ADR 0051）。
     * <p>
     * 试用期还没收过钱，不存在按天折算问题，直接换最省事；{@code ACTIVE} 换套餐必须走
     * {@link #schedulePlanChange}，在下一账期生效，避免已收资金需要退款。
     */
    public void changePlanNow(String planCode, Money amount, String planPriceId, Instant now) {
        Objects.requireNonNull(now, "变更时间不能为空");
        if (status != SubscriptionStatus.TRIALING) {
            throw new IllegalStateException("仅 TRIALING 订阅可以立即换套餐，当前: " + status);
        }
        applyPlan(planCode, amount, planPriceId);
        clearPendingPlanChange();
        this.updatedAt = now;
    }

    /**
     * 正常计费中升级套餐：立即切换金额，并按剩余时间补差（ADR 0052）。
     * <p>
     * 只接受更高的金额：降级要退款、资金流出，走 {@link #schedulePlanChange} 期末生效。补差账单由用例层
     * 用 {@code BillingProration} 算出后单独出，聚合不碰账单。
     */
    public void upgradePlanNow(String planCode, Money amount, String planPriceId, Instant now) {
        Objects.requireNonNull(now, "变更时间不能为空");
        if (status != SubscriptionStatus.ACTIVE) {
            throw new IllegalStateException("仅 ACTIVE 订阅可以升级套餐，当前: " + status);
        }
        validatePlanTarget(planCode, amount);
        if (amount.minorUnits() <= this.amount.minorUnits()) {
            throw new IllegalArgumentException("升级金额必须高于当前金额: " + amount.minorUnits());
        }
        applyPlan(planCode, amount, planPriceId);
        clearPendingPlanChange();
        this.updatedAt = now;
    }

    /**
     * 正常计费中降级并立即生效（ADR 0054），与 {@link #upgradePlanNow} 对称。
     * <p>
     * 只允许金额严格下降：等价与升级各有自己的入口，混用会漏掉补差或退款。
     */
    public void downgradePlanNow(String planCode, Money amount, String planPriceId, Instant now) {
        Objects.requireNonNull(now, "变更时间不能为空");
        if (status != SubscriptionStatus.ACTIVE) {
            throw new IllegalStateException("仅 ACTIVE 订阅可以降级套餐，当前: " + status);
        }
        validatePlanTarget(planCode, amount);
        if (amount.minorUnits() >= this.amount.minorUnits()) {
            throw new IllegalArgumentException("降级金额必须低于当前金额: " + amount.minorUnits());
        }
        applyPlan(planCode, amount, planPriceId);
        clearPendingPlanChange();
        this.updatedAt = now;
    }

    /**
     * 正常计费中换套餐：登记为下一账期生效，不动当前账期金额与已出账单（ADR 0051）。
     * <p>
     * 重复登记以最后一次为准；降级不产生退款、升级不补差价，需要立即生效走 M42-3 的按天折算。
     */
    public void schedulePlanChange(String planCode, Money amount, String planPriceId, Instant now) {
        Objects.requireNonNull(now, "变更时间不能为空");
        if (status != SubscriptionStatus.ACTIVE) {
            throw new IllegalStateException("仅 ACTIVE 订阅可以登记换套餐，当前: " + status);
        }
        validatePlanTarget(planCode, amount);
        this.pendingPlanCode = requireText(planCode, "套餐编码");
        this.pendingAmount = amount;
        this.pendingPlanPriceId = planPriceId;
        this.updatedAt = now;
    }

    /** 撤销尚未生效的换套餐登记；没有登记时不做任何事。 */
    public void cancelPendingPlanChange(Instant now) {
        Objects.requireNonNull(now, "变更时间不能为空");
        if (pendingPlanCode == null) {
            return;
        }
        clearPendingPlanChange();
        this.updatedAt = now;
    }

    /**
     * 推进到下一账期。已登记到期取消的订阅在此转为 CANCELED；有换套餐登记时先切换到新套餐，
     * 随后按新金额出账。
     */
    public void advancePeriod(Instant periodStart, Instant periodEnd, Instant now) {
        if (status != SubscriptionStatus.ACTIVE) {
            throw new IllegalStateException("仅 ACTIVE 订阅可以推进账期，当前: " + status);
        }
        requirePeriodStart(periodStart, periodEnd);
        Objects.requireNonNull(now, "变更时间不能为空");
        if (cancelAtPeriodEnd) {
            clearPendingPlanChange();
            transitionTo(SubscriptionStatus.CANCELED, now);
            return;
        }
        if (pendingPlanCode != null) {
            applyPlan(pendingPlanCode, pendingAmount, pendingPlanPriceId);
            clearPendingPlanChange();
        }
        this.currentPeriodStart = periodStart;
        this.currentPeriodEnd = periodEnd;
        this.updatedAt = now;
    }

    private void applyPlan(String planCode, Money amount, String planPriceId) {
        validatePlanTarget(planCode, amount);
        this.planCode = requireText(planCode, "套餐编码");
        this.amount = amount;
        this.planPriceId = planPriceId;
    }

    private void validatePlanTarget(String planCode, Money amount) {
        Objects.requireNonNull(amount, "金额不能为空");
        if (amount.isZero()) {
            throw new IllegalArgumentException("订阅金额必须大于 0");
        }
        if (!amount.currency().equals(this.amount.currency())) {
            throw new IllegalArgumentException(
                    "换套餐不可变更币种: " + this.amount.currency().getCurrencyCode());
        }
        if (this.planCode.equals(requireText(planCode, "套餐编码")) && this.amount.equals(amount)) {
            throw new IllegalArgumentException("套餐与金额均未变化");
        }
    }

    private void clearPendingPlanChange() {
        this.pendingPlanCode = null;
        this.pendingAmount = null;
        this.pendingPlanPriceId = null;
    }

    private void transitionTo(SubscriptionStatus next, Instant now) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalStateTransitionException(id, status, next);
        }
        this.status = next;
        this.updatedAt = Objects.requireNonNull(now, "变更时间不能为空");
    }

    private static Instant requirePeriodStart(Instant start, Instant end) {
        Objects.requireNonNull(start, "账期开始时间不能为空");
        Objects.requireNonNull(end, "账期结束时间不能为空");
        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("账期结束时间必须晚于开始时间");
        }
        return start;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + "不能为空");
        }
        return value;
    }

    public String id() {
        return id;
    }

    public String customerId() {
        return customerId;
    }

    public String planCode() {
        return planCode;
    }

    public Money amount() {
        return amount;
    }

    /** 当前金额来源的价目版本；为空表示来源不可考。 */
    public String planPriceId() {
        return planPriceId;
    }

    /** 待生效的套餐编码；为空表示没有待生效变更。 */
    public String pendingPlanCode() {
        return pendingPlanCode;
    }

    /** 待生效的每期金额；没有待生效变更时为空。 */
    public Money pendingAmount() {
        return pendingAmount;
    }

    /** 待生效金额来源的价目版本。 */
    public String pendingPlanPriceId() {
        return pendingPlanPriceId;
    }

    /** 是否有待生效的换套餐登记。 */
    public boolean hasPendingPlanChange() {
        return pendingPlanCode != null;
    }

    public Instant trialEnd() {
        return trialEnd;
    }

    public Instant createdAt() {
        return createdAt;
    }

    /** 账期规则快照；为空时续费沿用当前账期长度（存量订阅）。 */
    public BillingPeriod billingPeriod() {
        return billingPeriod;
    }

    /** 自然月锚定日；为空表示非自然月账期或存量订阅。 */
    public Integer periodAnchorDay() {
        return periodAnchorDay;
    }

    public SubscriptionStatus status() {
        return status;
    }

    public Instant currentPeriodStart() {
        return currentPeriodStart;
    }

    public Instant currentPeriodEnd() {
        return currentPeriodEnd;
    }

    public boolean isCancelAtPeriodEnd() {
        return cancelAtPeriodEnd;
    }

    /** 暂停起点，为空表示未暂停（ADR 0057）。 */
    public Instant pausedAt() {
        return pausedAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long version() {
        return version;
    }
}
