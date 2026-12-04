package io.github.rock.yichen.pay.core.payment;

/**
 * 非法的状态迁移。支付单、退款单共用。
 */
public class IllegalStateTransitionException extends RuntimeException {

    public IllegalStateTransitionException(String id, Enum<?> from, Enum<?> to) {
        super("单据 " + id + " 不允许从 " + from + " 迁移到 " + to);
    }
}
