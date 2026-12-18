package io.github.rock.yichen.pay.core.billing;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.IllegalStateTransitionException;
import java.time.Instant;
import java.util.Objects;

/**
 * 套餐聚合根。商户自己的商品目录：价格、账期长度与试用天数。
 * <p>
 * 金额是价格快照：创建订阅时复制进订阅，之后改套餐不影响存量订阅（ADR 0043）。
 * {@code periodDays} 是等长账期天数，不是自然月。
 */
public final class Plan {

    /** 套餐号，平台内全局唯一。 */
    private final String id;
    /** 商户内唯一的套餐编码，订阅上记录的就是它。 */
    private final String code;
    /** 展示名称。 */
    private final String name;
    /** 每期金额，创建订阅时复制进订阅；改价时同步为在售价目金额（ADR 0046）。 */
    private Money amount;
    /** 账期长度（天），按等长账期推进。 */
    private final int periodDays;
    /** 试用天数，至少 1 天。 */
    private final int trialDays;
    /** 创建时间。 */
    private final Instant createdAt;

    /** 当前状态，只能通过状态机迁移。 */
    private PlanStatus status;
    /** 最近一次变更时间。 */
    private Instant updatedAt;
    /** 乐观锁版本号，持久化更新成功时递增。 */
    private long version;

    private Plan(String id, String code, String name, Money amount, int periodDays, int trialDays, Instant createdAt) {
        this.id = requireText(id, "套餐号");
        this.code = requireText(code, "套餐编码");
        this.name = requireText(name, "套餐名称");
        this.amount = Objects.requireNonNull(amount, "金额不能为空");
        if (amount.isZero() || amount.minorUnits() < 0) {
            throw new IllegalArgumentException("套餐金额必须大于 0");
        }
        if (periodDays <= 0) {
            throw new IllegalArgumentException("账期天数必须大于 0");
        }
        if (trialDays < 1) {
            throw new IllegalArgumentException("试用天数至少 1 天");
        }
        this.periodDays = periodDays;
        this.trialDays = trialDays;
        this.createdAt = Objects.requireNonNull(createdAt, "创建时间不能为空");
        this.status = PlanStatus.ACTIVE;
        this.updatedAt = createdAt;
    }

    public static Plan create(
            String id, String code, String name, Money amount, int periodDays, int trialDays, Instant now) {
        return new Plan(id, code, name, amount, periodDays, trialDays, now);
    }

    /** 从持久化状态恢复，不再走构造期校验与初始状态。 */
    public static Plan restore(
            String id,
            String code,
            String name,
            Money amount,
            int periodDays,
            int trialDays,
            PlanStatus status,
            Instant createdAt,
            Instant updatedAt,
            long version) {
        Plan plan = new Plan(id, code, name, amount, periodDays, trialDays, createdAt);
        plan.status = Objects.requireNonNull(status, "套餐状态不能为空");
        plan.updatedAt = Objects.requireNonNull(updatedAt, "更新时间不能为空");
        plan.version = version;
        return plan;
    }

    /** 归档套餐：不能再用于创建新订阅，存量订阅不受影响。 */
    public void archive(Instant now) {
        if (!status.canTransitionTo(PlanStatus.ARCHIVED)) {
            throw new IllegalStateTransitionException(id, status, PlanStatus.ARCHIVED);
        }
        this.status = PlanStatus.ARCHIVED;
        this.updatedAt = Objects.requireNonNull(now, "变更时间不能为空");
    }

    /** 是否可以用于创建新订阅。 */
    public boolean usableForNewSubscription() {
        return status == PlanStatus.ACTIVE;
    }

    /**
     * 同步为新的在售价（ADR 0046）：只改套餐当前价与版本号，不动存量订阅。
     * <p>
     * 币种不允许变更：同一套餐跨币种会让存量订阅的金额快照失去可比性。
     * 价目版本的退役与新增由用例层在同一事务里完成，聚合只负责投影列。
     */
    public void reprice(Money newAmount, Instant now) {
        Objects.requireNonNull(newAmount, "金额不能为空");
        if (newAmount.isZero() || newAmount.minorUnits() < 0) {
            throw new IllegalArgumentException("套餐金额必须大于 0");
        }
        if (!newAmount.currency().equals(amount.currency())) {
            throw new IllegalArgumentException("套餐币种不可变更");
        }
        this.amount = newAmount;
        this.updatedAt = Objects.requireNonNull(now, "变更时间不能为空");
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

    public String code() {
        return code;
    }

    public String name() {
        return name;
    }

    public Money amount() {
        return amount;
    }

    public int periodDays() {
        return periodDays;
    }

    public int trialDays() {
        return trialDays;
    }

    public PlanStatus status() {
        return status;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long version() {
        return version;
    }
}
