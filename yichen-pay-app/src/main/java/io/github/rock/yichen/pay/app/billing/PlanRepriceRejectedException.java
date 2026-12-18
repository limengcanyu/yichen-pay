package io.github.rock.yichen.pay.app.billing;

/** 改价被拒绝：套餐已归档、币种变更或新价与当前在售价相同（ADR 0046）。 */
public class PlanRepriceRejectedException extends RuntimeException {

    public PlanRepriceRejectedException(String message) {
        super(message);
    }
}
