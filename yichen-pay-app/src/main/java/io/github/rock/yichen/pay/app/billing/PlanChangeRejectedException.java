package io.github.rock.yichen.pay.app.billing;

/** 换套餐被拒绝：套餐已归档、目标与当前套餐等价，或订阅状态不允许换套餐（ADR 0051）。 */
public class PlanChangeRejectedException extends RuntimeException {

    public PlanChangeRejectedException(String message) {
        super(message);
    }
}
