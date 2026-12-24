package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.payment.PaymentOrder;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 支付单仓储端口。
 */
public interface PaymentOrderRepository {

    Optional<PaymentOrder> findById(String id);

    /**
     * 加排他锁读取支付单（`SELECT … FOR UPDATE`，ADR 0127）。
     *
     * <p>用于把「这笔钱记没记过」的判断与记账动作放进同一段互斥区：回调与人工补账都读同一行，
     * 后到者一定看到先到者的提交结果。必须在事务中调用，否则锁随语句结束立即释放、等于没加。</p>
     */
    Optional<PaymentOrder> findByIdForUpdate(String id);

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
    default boolean insert(PaymentOrder order, String merchantId, String invoiceId) {
        return insert(order, merchantId, invoiceId, null);
    }

    /**
     * 插入支付单并写入归属商户、账单关联与本次扣款使用的支付方式。幂等冲突时返回 false，不抛异常。
     *
     * @param paymentMethodId 扣款使用的支付方式号，普通支付单为空；结果未知时按它取回 token 重放
     */
    boolean insert(PaymentOrder order, String merchantId, String invoiceId, String paymentMethodId);

    /** 查询扣款单使用的支付方式号，普通支付单为空。 */
    Optional<String> findPaymentMethodId(String paymentOrderId);

    /**
     * 查询结果未知的扣款单：关联账单、状态 {@code PAYING}，更新时间落在
     * {@code [updatedAtOrAfter, updatedAtOrBefore]} 区间内，按更新时间升序。
     * <p>
     * 区间下界用于跳过还没「安静」够的单，上界用于放弃超过重放窗口的历史单。
     */
    List<PaymentOrder> findUnknownCharges(Instant updatedAtOrAfter, Instant updatedAtOrBefore, int limit);

    /**
     * 查询已超过重放窗口、仍停在 {@code PAYING} 的扣款单，按更新时间升序。
     * 这类单不能再重放（幂等键可能已过期），只能做只读回查（ADR 0036）。
     */
    List<PaymentOrder> findParkedUnknownCharges(Instant updatedAtBefore, int limit);

    /** 统计已超过重放窗口、仍停在 {@code PAYING} 的扣款单数量，用于告警与人工核对。 */
    long countUnknownChargesBefore(Instant updatedAtBefore);

    /**
     * 查询需要回查渠道确认的普通支付单（ADR 0112）：不关联账单、状态 {@code PAYING}、
     * 已有渠道归属，更新时间落在 {@code (updatedAtOrAfter, updatedAtOrBefore]} 内，按更新时间升序。
     * <p>
     * 区间上界用于保证单已「安静」够久，下界用于放弃超过回查窗口的历史单；普通支付单没有幂等键，
     * 只能只读回查，绝不重放。
     */
    List<PaymentOrder> findRecoverablePayments(Instant updatedAtOrBefore, Instant updatedAtOrAfter, int limit);

    /** 统计已超出回查窗口、仍停在 {@code PAYING} 的普通支付单数量，需人工在渠道后台核对。 */
    long countRecoverableParked(Instant updatedAtBefore);

    /**
     * 上一条口径里**还没有人工结案标记**的数量（ADR 0119）。
     *
     * <p>告警和总览问的是「还需要人处理几张」，不是「库里还停着几张」——运营在控制台标记已核对之后，
     * 这张单不该继续催。客观量仍由 {@link #countRecoverableParked} 与
     * {@link #countUnknownChargesBefore} 提供，两个口径并存，不互相取代。</p>
     */
    long countUnreviewedRecoverableParked(Instant updatedAtBefore);

    /** 扣款未知单里还没有人工结案标记的数量（ADR 0119），口径同上。 */
    long countUnreviewedUnknownChargesBefore(Instant updatedAtBefore);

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
