package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.app.support.ColumnWidths;
import io.github.rock.yichen.pay.core.billing.PaymentMethod;
import io.github.rock.yichen.pay.core.billing.PaymentMethodStatus;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.port.PaymentMethodRepository;
import io.github.rock.yichen.pay.core.port.SubscriptionRepository;
import io.github.rock.yichen.pay.core.routing.GatewayRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 订阅支付方式用例：绑定（自动替换旧方法）、查询、解绑。
 * <p>
 * 对外只返回脱敏信息，token 只在绑定写入与后续扣款时使用，任何查询接口都不返回。
 */
@Service
public class PaymentMethodApplicationService {

    private static final int DEFAULT_LIST_LIMIT = 50;
    private static final int MAX_LIST_LIMIT = 200;

    private final PaymentMethodRepository paymentMethods;
    private final SubscriptionRepository subscriptions;
    private final GatewayRegistry gateways;
    private final Clock clock;

    public PaymentMethodApplicationService(
            PaymentMethodRepository paymentMethods,
            SubscriptionRepository subscriptions,
            GatewayRegistry gateways,
            Clock clock) {
        this.paymentMethods = paymentMethods;
        this.subscriptions = subscriptions;
        this.gateways = gateways;
        this.clock = clock;
    }

    /**
     * 绑定支付方式。同一订阅已有有效方法时先吊销旧的，调用方无需手动解绑。
     *
     * @throws NoSuchElementException 订阅不存在
     * @throws IllegalArgumentException 渠道未注册或字段不合法
     */
    public String bind(String subscriptionId, BindCommand command) {
        return bind(subscriptionId, command, null);
    }

    /** 绑定支付方式；{@code scopeMerchantId} 非空时订阅必须属于该商户（ADR 0038）。 */
    @Transactional
    public String bind(String subscriptionId, BindCommand command, String scopeMerchantId) {
        ColumnWidths.requireWithin(ColumnWidths.PAYMENT_METHOD_TOKEN, command.token());
        ColumnWidths.requireWithin(ColumnWidths.PAYMENT_METHOD_BRAND, command.brand());
        requireSubscription(subscriptionId, scopeMerchantId);
        gateways.require(command.provider());
        Instant now = clock.instant();

        Optional<PaymentMethod> active = paymentMethods.findActiveBySubscriptionId(subscriptionId);
        active.ifPresent(method -> {
            method.revoke(now);
            paymentMethods.update(method);
        });

        PaymentMethod method = PaymentMethod.create(
                "PM-" + UUID.randomUUID(),
                subscriptionId,
                command.provider(),
                command.token(),
                command.brand(),
                command.last4(),
                command.expMonth(),
                command.expYear(),
                now);
        try {
            paymentMethods.insert(method);
        } catch (DuplicateKeyException ex) {
            // 并发绑定撞上部分唯一索引：让调用方重试，不要写成两条 ACTIVE
            throw new OptimisticLockConflictException("支付方式并发绑定，请重试: " + subscriptionId);
        }
        return method.id();
    }

    public List<PaymentMethodDetail> list(String subscriptionId, int limit) {
        return list(subscriptionId, limit, null);
    }

    /** 查询订阅的支付方式；{@code scopeMerchantId} 非空时订阅必须属于该商户。 */
    public List<PaymentMethodDetail> list(String subscriptionId, int limit, String scopeMerchantId) {
        requireSubscription(subscriptionId, scopeMerchantId);
        return paymentMethods.findBySubscriptionId(subscriptionId, clamp(limit)).stream()
                .map(PaymentMethodApplicationService::toDetail)
                .toList();
    }

    public void revoke(String paymentMethodId) {
        revoke(paymentMethodId, null);
    }

    /**
     * 解绑支付方式；已吊销时保持幂等，不报错。
     *
     * @param scopeMerchantId 非空时支付方式所属订阅必须属于该商户
     */
    public void revoke(String paymentMethodId, String scopeMerchantId) {
        PaymentMethod method = paymentMethods
                .findById(paymentMethodId)
                .orElseThrow(() -> new NoSuchElementException("支付方式不存在: " + paymentMethodId));
        BillingMerchantScope.requireOwned(
                subscriptions.findMerchantId(method.subscriptionId()).orElse(null),
                scopeMerchantId,
                "支付方式",
                paymentMethodId);
        if (method.status() == PaymentMethodStatus.REVOKED) {
            return;
        }
        method.revoke(clock.instant());
        paymentMethods.update(method);
    }

    public PaymentMethodDetail detail(String paymentMethodId) {
        return detail(paymentMethodId, null);
    }

    /**
     * 单个支付方式的脱敏详情；{@code scopeMerchantId} 非空时所属订阅必须属于该商户（ADR 0048）。
     */
    public PaymentMethodDetail detail(String paymentMethodId, String scopeMerchantId) {
        PaymentMethod method = paymentMethods
                .findById(paymentMethodId)
                .orElseThrow(() -> new NoSuchElementException("支付方式不存在: " + paymentMethodId));
        BillingMerchantScope.requireOwned(
                subscriptions.findMerchantId(method.subscriptionId()).orElse(null),
                scopeMerchantId,
                "支付方式",
                paymentMethodId);
        return toDetail(method);
    }

    private void requireSubscription(String subscriptionId, String scopeMerchantId) {
        if (subscriptions.findById(subscriptionId).isEmpty()) {
            throw new NoSuchElementException("订阅不存在: " + subscriptionId);
        }
        BillingMerchantScope.requireOwned(
                subscriptions.findMerchantId(subscriptionId).orElse(null), scopeMerchantId, "订阅", subscriptionId);
    }

    private static PaymentMethodDetail toDetail(PaymentMethod method) {
        return new PaymentMethodDetail(
                method.id(),
                method.subscriptionId(),
                method.provider(),
                method.brand(),
                method.last4(),
                method.expMonth(),
                method.expYear(),
                method.status().name(),
                method.createdAt(),
                method.updatedAt());
    }

    private static int clamp(int limit) {
        if (limit <= 0) {
            return DEFAULT_LIST_LIMIT;
        }
        return Math.min(limit, MAX_LIST_LIMIT);
    }

    public record BindCommand(
            String provider, String token, String brand, String last4, Integer expMonth, Integer expYear) {}

    /** 对外展示的支付方式，刻意不包含 token。 */
    public record PaymentMethodDetail(
            String id,
            String subscriptionId,
            String provider,
            String brand,
            String last4,
            Integer expMonth,
            Integer expYear,
            String status,
            Instant createdAt,
            Instant updatedAt) {}
}
