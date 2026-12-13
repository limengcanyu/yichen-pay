package io.github.rock.yichen.pay.core.routing;

import io.github.rock.yichen.pay.core.port.PaymentGateway;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 多渠道注册表与默认路由策略。
 * <p>
 * 路由顺序为「默认渠道优先，其余按注册顺序」。支付单一旦选定渠道，退款与回调必须通过
 * {@link #require(String)} 回到原渠道，不能重新按默认渠道路由。
 */
public final class GatewayRegistry {

    /** 默认渠道标识，路由时优先尝试。 */
    private final String preferredProvider;
    /** 已注册渠道，保持注入顺序作为兜底路由顺序。 */
    private final List<PaymentGateway> gateways;
    /** 按渠道标识索引，退款与回调按支付单记录的渠道精确回查。 */
    private final Map<String, PaymentGateway> byProvider;

    public GatewayRegistry(String preferredProvider, List<PaymentGateway> gateways) {
        if (preferredProvider == null || preferredProvider.isBlank()) {
            throw new IllegalArgumentException("默认渠道不能为空");
        }
        Objects.requireNonNull(gateways, "渠道列表不能为空");
        if (gateways.isEmpty()) {
            throw new IllegalArgumentException("至少需要注册一个支付渠道");
        }

        Map<String, PaymentGateway> registered = new LinkedHashMap<>();
        for (PaymentGateway gateway : gateways) {
            Objects.requireNonNull(gateway, "支付渠道不能为空");
            String provider = gateway.provider();
            if (provider == null || provider.isBlank()) {
                throw new IllegalArgumentException("渠道标识不能为空");
            }
            if (registered.putIfAbsent(provider, gateway) != null) {
                throw new IllegalArgumentException("渠道标识重复: " + provider);
            }
        }
        if (!registered.containsKey(preferredProvider)) {
            throw new IllegalArgumentException("默认渠道未注册: " + preferredProvider);
        }

        this.preferredProvider = preferredProvider;
        this.gateways = List.copyOf(registered.values());
        this.byProvider = Collections.unmodifiableMap(registered);
    }

    /** 按路由策略返回候选渠道，默认渠道排在最前。 */
    public List<PaymentGateway> routingOrder() {
        List<PaymentGateway> ordered = new ArrayList<>(gateways.size());
        for (PaymentGateway gateway : gateways) {
            if (gateway.provider().equals(preferredProvider)) {
                ordered.add(0, gateway);
            } else {
                ordered.add(gateway);
            }
        }
        return List.copyOf(ordered);
    }

    /** 按渠道标识精确查找，未注册时抛异常。 */
    public PaymentGateway require(String provider) {
        PaymentGateway gateway = byProvider.get(provider);
        if (gateway == null) {
            throw new IllegalArgumentException("未注册的支付渠道: " + provider);
        }
        return gateway;
    }

    public String preferredProvider() {
        return preferredProvider;
    }

    public List<String> providers() {
        return List.copyOf(byProvider.keySet());
    }
}
