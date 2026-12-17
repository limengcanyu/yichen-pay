package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.payment.PaymentOrder;
import java.time.Instant;
import java.util.Optional;

/**
 * 支付单仓储端口。
 */
public interface PaymentOrderRepository {

    Optional<PaymentOrder> findById(String id);

    /** 查询支付单归属商户，用于开放 API 的租户归属校验。 */
    Optional<String> findMerchantId(String paymentOrderId);

    /** 幂等键在商户范围内唯一。 */
    Optional<PaymentOrder> findByMerchantOrderNoAndIdempotencyKey(
            String merchantId, String merchantOrderNo, String idempotencyKey);

    /**
     * 插入支付单并写入归属商户。幂等冲突时返回 false，不抛异常。
     */
    default boolean insert(PaymentOrder order, String merchantId) {
        return insert(order, merchantId, null);
    }

    /**
     * 插入支付单并写入归属商户与账单关联。幂等冲突时返回 false，不抛异常。
     *
     * @param invoiceId 关联账单号，普通支付单为空
     */
    boolean insert(PaymentOrder order, String merchantId, String invoiceId);

    /** 查询账单的在途支付单（{@code CREATED} / {@code PAYING}）。 */
    Optional<PaymentOrder> findActiveByInvoiceId(String invoiceId);

    /** 查询支付单关联的账单号，普通支付单为空。 */
    Optional<String> findInvoiceId(String paymentOrderId);

    /**
     * 账单下已失败的扣款次数与最近一次失败时间，用于自动扣款的重试阶梯。
     * 没有失败记录时返回空。
     */
    Optional<ChargeFailureStats> chargeFailureStats(String invoiceId);

    /** 扣款失败统计，该一次扣款尝试都已失败并落 {@code FAILED}。 */
    record ChargeFailureStats(int failedAttempts, Instant lastFailedAt) {}

    /**
     * 删除仍处于 {@code CREATED} 的预占单；状态已推进时返回 false，不删除任何数据。
     * 仅用于渠道未受理时释放幂等键，已提交渠道的支付单不可删。
     */
    boolean deleteCreated(String id);

    void update(PaymentOrder order);
}
