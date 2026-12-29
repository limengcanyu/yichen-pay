package io.github.rock.yichen.pay.app.security;

import java.util.List;

/**
 * 开放 API 的路径清单（ADR 0198）。
 * <p>
 * 同一条路径要在四个地方生效：{@link ApiKeyFilter} 决定「要不要验 API Key」，
 * {@code RateLimitFilter} 决定「要不要按 IP 限流」，{@code MerchantRateLimitFilter} 决定「要不要计入商户配额」，
 * {@code ConsoleSecurityConfig} 决定「要不要放行 CSRF」。这四处此前各自列一遍字面量，新增一个
 * {@code /api/plans} 时四处抄了三处、商户配额那处漏了——商户密钥可以无限刷套餐接口。清单只能有一份。
 */
public final class ApiPaths {

    /** 受 API Key 保护的开放 API 前缀；不在这些前缀下的控制器默认对匿名开放。 */
    public static final List<String> PROTECTED = List.of(
            "/api/payments",
            "/api/reconciliation",
            "/api/dev",
            "/api/subscriptions",
            "/api/invoices",
            "/api/payment-methods",
            "/api/plans");

    /** 商户密钥可访问的前缀，必须是 {@link #PROTECTED} 的子集；对账与调试仍只允许平台密钥。 */
    public static final List<String> MERCHANT_ALLOWED =
            List.of("/api/payments", "/api/subscriptions", "/api/invoices", "/api/payment-methods", "/api/plans");

    /** 刻意对匿名开放的前缀：渠道通知由适配器验签，不走 API Key。 */
    public static final List<String> PUBLIC = List.of("/api/notifications");

    private ApiPaths() {}

    /**
     * 路径是否落在任一前缀下（按路径段匹配：{@code /api/plans} 命中 {@code /api/plans/PLAN-1}，
     * 但不命中 {@code /api/plans-archive}）。
     */
    public static boolean matches(List<String> prefixes, String path) {
        return prefixes.stream().anyMatch(prefix -> matches(prefix, path));
    }

    /** 单个前缀的路径段匹配。 */
    public static boolean matches(String prefix, String path) {
        return path != null && (path.equals(prefix) || path.startsWith(prefix + "/"));
    }
}
