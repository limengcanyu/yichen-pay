package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.payment.PaymentOrder;

import java.util.Optional;

/**
 * 支付单仓储端口。
 */
public interface PaymentOrderRepository {

    Optional<PaymentOrder> findById(String id);

    Optional<PaymentOrder> findByMerchantOrderNoAndIdempotencyKey(String merchantOrderNo, String idempotencyKey);

    /**
     * 插入支付单。幂等冲突时返回 false，不抛异常。
     */
    boolean insert(PaymentOrder order);

    void update(PaymentOrder order);
}
