package io.github.rock.yichen.pay.core.billing;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.IllegalStateTransitionException;
import java.time.Instant;
import java.util.Objects;

/**
 * 套餐价目版本（ADR 0046）。
 * <p>
 * 一个套餐可以有多个版本，{@code ACTIVE} 的那一版是当前在售价。改价不退钱也不改存量订阅：
 * 订阅金额仍是创建时的快照，续费出账不读最新价目。
 * <p>
 * {@code effectiveFrom} 只是记录语义（本价从何时起对新建订阅生效），不参与任何计算。
 */
public final class PlanPrice {

    /** 价目号，平台内全局唯一。 */
    private final String id;
    /** 所属套餐。 */
    private final String planId;
    /** 套餐内版本号，从 1 递增。 */
    private final int versionNo;
    /** 本版本金额。 */
    private final Money amount;
    /** 本版本对新建订阅生效的时间点，仅作记录。 */
    private final Instant effectiveFrom;
    /** 创建时间。 */
    private final Instant createdAt;

    /** 当前状态，只能通过状态机迁移。 */
    private PlanPriceStatus status;
    /** 退役时间；{@code status} 为 {@code RETIRED} 时必有值。 */
    private Instant retiredAt;

    private PlanPrice(String id, String planId, int versionNo, Money amount, Instant effectiveFrom, Instant createdAt) {
        this.id = requireText(id, "价目号");
        this.planId = requireText(planId, "套餐号");
        if (versionNo < 1) {
            throw new IllegalArgumentException("价目版本号至少为 1");
        }
        this.amount = Objects.requireNonNull(amount, "金额不能为空");
        if (amount.isZero() || amount.minorUnits() < 0) {
            throw new IllegalArgumentException("价目金额必须大于 0");
        }
        this.versionNo = versionNo;
        this.effectiveFrom = Objects.requireNonNull(effectiveFrom, "生效时间不能为空");
        this.createdAt = Objects.requireNonNull(createdAt, "创建时间不能为空");
        this.status = PlanPriceStatus.ACTIVE;
    }

    public static PlanPrice create(
            String id, String planId, int versionNo, Money amount, Instant effectiveFrom, Instant now) {
        return new PlanPrice(id, planId, versionNo, amount, effectiveFrom, now);
    }

    /** 从持久化状态恢复，不再走构造期校验与初始状态。 */
    public static PlanPrice restore(
            String id,
            String planId,
            int versionNo,
            Money amount,
            Instant effectiveFrom,
            PlanPriceStatus status,
            Instant retiredAt,
            Instant createdAt) {
        PlanPrice price = new PlanPrice(id, planId, versionNo, amount, effectiveFrom, createdAt);
        price.status = Objects.requireNonNull(status, "价目状态不能为空");
        price.retiredAt = retiredAt;
        return price;
    }

    /** 退役：被更新的价目版本替换。只能从 {@code ACTIVE} 发起。 */
    public void retire(Instant now) {
        if (!status.canTransitionTo(PlanPriceStatus.RETIRED)) {
            throw new IllegalStateTransitionException(id, status, PlanPriceStatus.RETIRED);
        }
        this.status = PlanPriceStatus.RETIRED;
        this.retiredAt = Objects.requireNonNull(now, "退役时间不能为空");
    }

    /** 是否在售。 */
    public boolean isActive() {
        return status == PlanPriceStatus.ACTIVE;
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

    public String planId() {
        return planId;
    }

    public int versionNo() {
        return versionNo;
    }

    public Money amount() {
        return amount;
    }

    public Instant effectiveFrom() {
        return effectiveFrom;
    }

    public PlanPriceStatus status() {
        return status;
    }

    public Instant retiredAt() {
        return retiredAt;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
