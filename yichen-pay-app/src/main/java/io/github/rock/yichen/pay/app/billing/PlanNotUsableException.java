package io.github.rock.yichen.pay.app.billing;

/** 套餐已归档，不能再用于创建新订阅（ADR 0043）。 */
public class PlanNotUsableException extends RuntimeException {

    public PlanNotUsableException(String code, String status) {
        super("套餐不可用于创建新订阅: " + code + " (" + status + ")");
    }
}
