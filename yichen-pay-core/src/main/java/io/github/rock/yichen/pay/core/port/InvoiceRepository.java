package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.billing.Invoice;
import io.github.rock.yichen.pay.core.billing.InvoiceKind;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** 账单聚合持久化端口。 */
public interface InvoiceRepository {

    Optional<Invoice> findById(String id);

    /** 按订阅查询账单，按账期开始时间倒序。 */
    List<Invoice> findBySubscriptionId(String subscriptionId, int limit);

    /**
     * 按订阅与账单类型查询（ADR 0055）；{@code kind} 为空表示不过滤。
     * <p>
     * 默认实现在内存过滤，{@link #findBySubscriptionId(String, int)} 的 {@code limit} 语义会变：
     * 真实实现应把过滤下推，保证 {@code limit} 是在过滤之后生效。
     */
    default List<Invoice> findBySubscriptionId(String subscriptionId, InvoiceKind kind, int limit) {
        List<Invoice> invoices = findBySubscriptionId(subscriptionId, limit);
        if (kind == null) {
            return invoices;
        }
        return invoices.stream().filter(invoice -> invoice.kind() == kind).toList();
    }

    /** 同一订阅同一账期最多一张账单，用于出账幂等。 */
    Optional<Invoice> findBySubscriptionIdAndPeriodStart(String subscriptionId, Instant periodStart);

    /** 逾期扫描：{@code OPEN} 且到期时间早于等于该时刻的账单，按到期时间正序。 */
    List<Invoice> findOpenDueBefore(Instant asOf, int limit);

    void insert(Invoice invoice);

    /** 带版本条件更新，版本不匹配时抛 {@code OptimisticLockConflictException}。 */
    void update(Invoice invoice);
}
