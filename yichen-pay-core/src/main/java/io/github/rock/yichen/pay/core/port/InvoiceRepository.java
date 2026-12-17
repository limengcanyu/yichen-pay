package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.billing.Invoice;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** 账单聚合持久化端口。 */
public interface InvoiceRepository {

    Optional<Invoice> findById(String id);

    /** 按订阅查询账单，按账期开始时间倒序。 */
    List<Invoice> findBySubscriptionId(String subscriptionId, int limit);

    /** 同一订阅同一账期最多一张账单，用于出账幂等。 */
    Optional<Invoice> findBySubscriptionIdAndPeriodStart(String subscriptionId, Instant periodStart);

    void insert(Invoice invoice);

    /** 带版本条件更新，版本不匹配时抛 {@code OptimisticLockConflictException}。 */
    void update(Invoice invoice);
}
