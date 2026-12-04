package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.payment.RefundOrder;

import java.util.Optional;

/**
 * 退款单仓储端口。
 */
public interface RefundOrderRepository {

    Optional<RefundOrder> findById(String id);

    Optional<RefundOrder> findByPaymentOrderIdAndIdempotencyKey(String paymentOrderId, String idempotencyKey);

    boolean insert(RefundOrder order);

    void update(RefundOrder order);
}
