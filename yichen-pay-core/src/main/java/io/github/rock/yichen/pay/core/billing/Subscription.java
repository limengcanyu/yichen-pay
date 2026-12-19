package io.github.rock.yichen.pay.core.billing;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.IllegalStateTransitionException;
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
    /** 套餐编码，决定计费规则与价格。 */
    private final String planCode;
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
            Integer periodAnchorDay) {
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
                periodAnchorDay);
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
                periodAnchorDay);
        subscription.status = Objects.requireNonNull(status, "订阅状态不能为空");
        subscription.cancelAtPeriodEnd = cancelAtPeriodEnd;
        subscription.updatedAt = Objects.requireNonNull(updatedAt, "更新时间不能为空");
        subscription.version = version;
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
     * 取消订阅。试用中或逾期状态立即取消；正常计费状态登记为到期取消。
     */
    public void cancel(Instant now) {
        Objects.requireNonNull(now, "变更时间不能为空");
        if (status == SubscriptionStatus.ACTIVE) {
            this.cancelAtPeriodEnd = true;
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
     * 推进到下一账期。已登记到期取消的订阅在此转为 CANCELED。
     */
    public void advancePeriod(Instant periodStart, Instant periodEnd, Instant now) {
        if (status != SubscriptionStatus.ACTIVE) {
            throw new IllegalStateException("仅 ACTIVE 订阅可以推进账期，当前: " + status);
        }
        requirePeriodStart(periodStart, periodEnd);
        Objects.requireNonNull(now, "变更时间不能为空");
        if (cancelAtPeriodEnd) {
            transitionTo(SubscriptionStatus.CANCELED, now);
            return;
        }
        this.currentPeriodStart = periodStart;
        this.currentPeriodEnd = periodEnd;
        this.updatedAt = now;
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

    public Instant updatedAt() {
        return updatedAt;
    }

    public long version() {
        return version;
    }
}
