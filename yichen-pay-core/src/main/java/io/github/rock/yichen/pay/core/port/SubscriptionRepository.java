package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.billing.Subscription;
import java.util.List;
import java.util.Optional;

/** 订阅聚合持久化端口。 */
public interface SubscriptionRepository {

    Optional<Subscription> findById(String id);

    /** 按客户查询订阅，按创建时间倒序。 */
    List<Subscription> findByCustomerId(String customerId, int limit);

    void insert(Subscription subscription);

    /** 带版本条件更新，版本不匹配时抛 {@code OptimisticLockConflictException}。 */
    void update(Subscription subscription);
}
