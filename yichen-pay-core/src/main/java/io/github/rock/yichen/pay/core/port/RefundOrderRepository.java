package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.payment.RefundOrder;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 退款单仓储端口。
 */
public interface RefundOrderRepository {

    Optional<RefundOrder> findById(String id);

    Optional<RefundOrder> findByPaymentOrderIdAndIdempotencyKey(String paymentOrderId, String idempotencyKey);

    boolean insert(RefundOrder order);

    void update(RefundOrder order);

    /** 查询长时间停留在 PROCESSING 的退款单，用于崩溃后的补偿收敛。 */
    List<RefundOrder> findStaleProcessing(Instant updatedBefore, int limit);
}
