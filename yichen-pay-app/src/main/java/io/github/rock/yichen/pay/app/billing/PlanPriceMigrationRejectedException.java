package io.github.rock.yichen.pay.app.billing;

/**
 * 存量订阅迁移到新价目的前置条件不满足（ADR 0047）。
 * <p>
 * 映射为 HTTP 409：套餐已归档、来源价目不存在或仍在售、目标价目不是在售价、来源与目标相同。
 */
public class PlanPriceMigrationRejectedException extends RuntimeException {

    public PlanPriceMigrationRejectedException(String message) {
        super(message);
    }
}
