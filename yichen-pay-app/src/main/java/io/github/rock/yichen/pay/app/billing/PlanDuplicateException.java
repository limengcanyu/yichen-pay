package io.github.rock.yichen.pay.app.billing;

/** 同一商户内套餐编码已存在（ADR 0043）。 */
public class PlanDuplicateException extends RuntimeException {

    public PlanDuplicateException(String code) {
        super("套餐编码已存在: " + code);
    }
}
