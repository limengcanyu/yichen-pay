package io.github.rock.yichen.pay.core.payment;

/**
 * 乐观锁冲突：聚合在本次事务内已被其他请求修改。
 */
public class OptimisticLockConflictException extends RuntimeException {

    public OptimisticLockConflictException(String message) {
        super(message);
    }
}
