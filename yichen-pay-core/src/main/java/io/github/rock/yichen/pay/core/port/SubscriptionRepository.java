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

    /** 以默认商户落库，兼容未接入商户维度的调用方。 */
    default void insert(Subscription subscription) {
        insert(subscription, "MRC-DEFAULT");
    }

    /** 落库并记录订阅归属的商户（ADR 0037），账单、扣款单沿订阅继承这个归属。 */
    void insert(Subscription subscription, String merchantId);

    /** 查询订阅归属的商户，用于扣款单继承归属。 */
    java.util.Optional<String> findMerchantId(String subscriptionId);

    /** 带版本条件更新，版本不匹配时抛 {@code OptimisticLockConflictException}。 */
    void update(Subscription subscription);
}
