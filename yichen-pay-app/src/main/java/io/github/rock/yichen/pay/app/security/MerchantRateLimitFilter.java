package io.github.rock.yichen.pay.app.security;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 单实例、按商户维度的开放接口配额。
 *
 * <p>必须排在 {@link ApiKeyFilter} 之后：只有通过商户密钥鉴权的请求才会带上
 * {@link ApiKeyFilter#MERCHANT_KEY_ATTRIBUTE}，平台全局密钥与控制台会话接口不受此配额约束。
 * 配额优先取商户独立配置 {@link ApiKeyFilter#MERCHANT_QUOTA_ATTRIBUTE}，未配置时回退到
 * {@code yichen.rate-limit.merchant-requests-per-minute}；两者都 <= 0 时该请求不受限。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 40)
public class MerchantRateLimitFilter extends OncePerRequestFilter {

    private static final List<String> LIMITED_PREFIXES = List.of(
            "/api/payments",
            "/api/reconciliation",
            "/api/dev",
            "/api/subscriptions",
            "/api/invoices",
            "/api/payment-methods");
    private static final String REJECTED_BODY = "{\"message\":\"商户请求超出配额，请稍后重试\"}";

    /** 全局回退配额；商户未配置独立配额时使用，<=0 表示不限制。 */
    private final int defaultRequestsPerMinute;

    private final TokenBucketRegistry merchants;
    private final Counter rejected;

    public MerchantRateLimitFilter(
            @Value("${yichen.rate-limit.merchant-requests-per-minute:0}") int requestsPerMinute,
            @Value("${yichen.rate-limit.max-clients:10000}") int maxClients,
            MeterRegistry registry) {
        this.defaultRequestsPerMinute = Math.max(0, requestsPerMinute);
        this.merchants = new TokenBucketRegistry(maxClients, Duration.ofMinutes(10));
        this.rejected = Counter.builder("yichen.merchant_rate_limit.rejected")
                .description("按商户配额被限流的请求数")
                .register(registry);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (request.getAttribute(ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE) == null || quota(request) <= 0) {
            return true;
        }
        String path = request.getRequestURI();
        return LIMITED_PREFIXES.stream().noneMatch(prefix -> path.equals(prefix) || path.startsWith(prefix + "/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        int quota = quota(request);
        Object merchantId = request.getAttribute(ApiKeyFilter.MERCHANT_ATTRIBUTE);
        String merchant = merchantId == null ? "unknown" : merchantId.toString();
        if (!merchants.tryAcquire(merchant, quota)) {
            rejected.increment();
            response.setStatus(429);
            response.setHeader("Retry-After", String.valueOf((long) Math.ceil(60.0 / quota)));
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType("application/json");
            response.getWriter().write(REJECTED_BODY);
            return;
        }
        filterChain.doFilter(request, response);
    }

    /** 商户独立配额优先；未配置或非正数时回退全局，全局也未开启则返回 0。 */
    private int quota(HttpServletRequest request) {
        Object configured = request.getAttribute(ApiKeyFilter.MERCHANT_QUOTA_ATTRIBUTE);
        if (configured instanceof Integer merchantQuota && merchantQuota > 0) {
            return merchantQuota;
        }
        return defaultRequestsPerMinute;
    }
}
