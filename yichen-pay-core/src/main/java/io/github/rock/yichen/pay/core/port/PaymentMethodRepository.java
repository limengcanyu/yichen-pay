package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.billing.PaymentMethod;
import java.util.List;
import java.util.Optional;

/** 订阅支付方式仓储端口。token 只在写入与扣款时读取，不对外暴露。 */
public interface PaymentMethodRepository {

    void insert(PaymentMethod method);

    Optional<PaymentMethod> findById(String id);

    Optional<PaymentMethod> findActiveBySubscriptionId(String subscriptionId);

    List<PaymentMethod> findBySubscriptionId(String subscriptionId, int limit);

    /** 按 {@code version} 乐观锁更新，版本不匹配抛 {@code OptimisticLockConflictException}。 */
    void update(PaymentMethod method);
}
