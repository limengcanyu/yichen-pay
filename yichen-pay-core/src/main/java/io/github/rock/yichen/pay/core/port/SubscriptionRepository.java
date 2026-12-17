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
     * 计费任务扫描：ACTIVE 且当前账期已到期的订阅，按账期结束时间正序。
     *
     * @param asOf  账期结束时间早于等于该时刻即视为到期
     * @param limit 单批上限
     */
    List<Subscription> findDueForBilling(Instant asOf, int limit);

    void insert(Subscription subscription);

    /** 带版本条件更新，版本不匹配时抛 {@code OptimisticLockConflictException}。 */
    void update(Subscription subscription);
}
