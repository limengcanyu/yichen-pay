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

    /**
     * 加排他锁读取退款单（`SELECT … FOR UPDATE`，ADR 0127）：退款回调与退款补账互斥的那把锁。
     * 必须在事务中调用。
     */
    Optional<RefundOrder> findByIdForUpdate(String id);

    Optional<RefundOrder> findByPaymentOrderIdAndIdempotencyKey(String paymentOrderId, String idempotencyKey);

    boolean insert(RefundOrder order);

    void update(RefundOrder order);

    /** 查询长时间停留在 PROCESSING 的退款单，用于崩溃后的补偿收敛。 */
    List<RefundOrder> findStaleProcessing(Instant updatedBefore, int limit);
}
