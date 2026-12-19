package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.billing.Subscription;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** 订阅聚合持久化端口。 */
public interface SubscriptionRepository {

    Optional<Subscription> findById(String id);

    /** 按客户查询订阅，按创建时间倒序。 */
    List<Subscription> findByCustomerId(String customerId, int limit);

    /**
     * 按客户查询订阅，{@code merchantId} 非空时只返回该商户的订阅（ADR 0038）。
     * <p>
     * 默认回落到不限商户的版本，仅供不支持商户维度的实现使用；JDBC 实现必须覆写，
     * 否则限制会退化成内存过滤，{@code limit} 语义失真。
     */
    default List<Subscription> findByCustomerId(String customerId, String merchantId, int limit) {
        return findByCustomerId(customerId, limit);
    }

    /**
     * 计费任务扫描：ACTIVE 且当前账期已到期的订阅，按账期结束时间正序。
     *
     * @param asOf  账期结束时间早于等于该时刻即视为到期
     * @param limit 单批上限
     */
    List<Subscription> findDueForBilling(Instant asOf, int limit);

    /**
     * 逾期收口扫描：{@code PAST_DUE} 且最近更新时间早于等于 {@code cutoff} 的订阅（ADR 0039）。
     * <p>
     * 用 {@code updated_at} 代替「进入逾期时间」：{@code PAST_DUE} 期间扣款任务不会写库，
     * 该时间在实践上就是进入逾期的时间点。
     *
     * @param cutoff 逾期起点上限，早于等于该时刻视为已过宽限期
     * @param limit  单批上限
     */
    List<Subscription> findPastDueBefore(Instant cutoff, int limit);

    /** 已过宽限期仍处 {@code PAST_DUE} 的订阅数，供收口任务刷新指标。 */
    long countPastDueBefore(Instant cutoff);

    /**
     * 试用到期扫描：{@code TRIALING} 且试用结束时间早于等于 {@code asOf} 的订阅（ADR 0050），
     * 按试用结束时间正序。
     */
    List<Subscription> findTrialExpired(Instant asOf, int limit);

    /** 试用已到期仍处 {@code TRIALING} 的订阅数，供任务刷新指标。 */
    long countTrialExpired(Instant asOf);

    /** 以默认商户落库，兼容未接入商户维度的调用方。 */
    default void insert(Subscription subscription) {
        insert(subscription, "MRC-DEFAULT", null);
    }

    /** 落库并记录订阅归属的商户（ADR 0037），账单、扣款单沿订阅继承这个归属。 */
    default void insert(Subscription subscription, String merchantId) {
        insert(subscription, merchantId, null);
    }

    /**
     * 落库并记录归属商户与金额来源的价目版本（ADR 0046）。
     * <p>
     * {@code planPriceId} 只在表上留痕，不进聚合：订阅金额是快照，续费出账不读最新价目。
     */
    void insert(Subscription subscription, String merchantId, String planPriceId);

    /** 查询订阅归属的商户，用于扣款单继承归属。 */
    java.util.Optional<String> findMerchantId(String subscriptionId);

    /** 带版本条件更新，版本不匹配时抛 {@code OptimisticLockConflictException}。 */
    void update(Subscription subscription);

    /**
     * 价目迁移扫描（ADR 0047）：同商户同套餐编码、状态为 {@code TRIALING} / {@code ACTIVE}，
     * 且来源价目为 {@code fromPriceId}，或来源为空但金额等于 {@code fromAmountMinor} 的订阅。
     * <p>
     * 来源为空是 ADR 0046 的兼容分支（M39 之前创建、或价目缺失时回退套餐投影）；
     * 金额被人工改过（与来源价目不一致）且没有来源的订阅不会被命中，避免覆盖人工定价。
     */
    List<Subscription> findMigratable(
            String merchantId, String planCode, String fromPriceId, long fromAmountMinor, int limit);

    /** 与 {@link #findMigratable} 同条件的订阅数，供调用方判断还需要跑几轮。 */
    long countMigratable(String merchantId, String planCode, String fromPriceId, long fromAmountMinor);

    /**
     * 迁移写回：只改金额快照与来源价目，{@code updated_at} 保持原值（ADR 0047）。
     * <p>
     * 版本不匹配抛 {@code OptimisticLockConflictException}。
     */
    void updatePrice(Subscription subscription, String planPriceId);
}
