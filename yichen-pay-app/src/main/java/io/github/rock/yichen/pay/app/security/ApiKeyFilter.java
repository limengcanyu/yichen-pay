package io.github.rock.yichen.pay.app.security;

import io.github.rock.yichen.pay.app.console.MerchantApiKeyRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * API Key 鉴权。支持两种密钥：
 * <ul>
 *   <li>全局密钥 {@code YICHEN_API_KEY}：映射到默认商户，可访问全部受保护接口；</li>
 *   <li>商户密钥：由控制台签发，只能访问支付与订阅子树（{@code /api/payments}、
 *       {@code /api/subscriptions}、{@code /api/invoices}、{@code /api/payment-methods}、
 *       {@code /api/plans}），数据归属签发商户（ADR 0038 / 0043）。</li>
 * </ul>
 * 商户密钥还要求所属商户为 ACTIVE 且未过期；两者都未配置（或无 ACTIVE 商户密钥）时
 * 保持开放模式，兼容本地开发。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 30)
public class ApiKeyFilter extends OncePerRequestFilter {

    public static final String HEADER_NAME = "X-API-Key";
    public static final String MERCHANT_ATTRIBUTE = "yichen.merchantId";
    /** 标记本次请求使用了控制台签发的商户密钥，平台全局密钥不设置该属性。 */
    public static final String MERCHANT_KEY_ATTRIBUTE = "yichen.merchantKey";
    /** 商户独立配额；未配置时不存在，由限流过滤器回退到全局配额。 */
    public static final String MERCHANT_QUOTA_ATTRIBUTE = "yichen.merchantQuota";

    private static final List<String> PROTECTED_PREFIXES = List.of(
            "/api/payments",
            "/api/reconciliation",
            "/api/dev",
            "/api/subscriptions",
            "/api/invoices",
            "/api/payment-methods",
            "/api/plans");
    /** 商户密钥可访问的路径前缀；对账与调试接口仍只允许平台密钥。 */
    private static final List<String> MERCHANT_ALLOWED_PREFIXES =
            List.of("/api/payments", "/api/subscriptions", "/api/invoices", "/api/payment-methods", "/api/plans");

    private static final String MERCHANT_STATUS_ACTIVE = "ACTIVE";
    private static final String UNAUTHORIZED_BODY = "{\"message\":\"API Key 缺失或无效\"}";
    private static final String EXPIRED_BODY = "{\"message\":\"API Key 已过期\"}";
    private static final String MERCHANT_SUSPENDED_BODY = "{\"message\":\"商户已停用，API Key 暂不可用\"}";
    private static final String FORBIDDEN_BODY = "{\"message\":\"该 API Key 无权访问此接口\"}";

    /** 平台全局密钥；为空表示未配置，此时仅依赖商户密钥或开放模式。 */
    private final byte[] globalKey;
    /** 全局密钥映射的默认商户，用于开放 API 写入归属。 */
    private final String defaultMerchantId;

    private final MerchantApiKeyRepository merchantKeys;
    private final Clock clock;

    public ApiKeyFilter(
            @Value("${yichen.security.api-key:}") String apiKey,
            @Value("${yichen.console.default-merchant-id:MRC-DEFAULT}") String defaultMerchantId,
            MerchantApiKeyRepository merchantKeys,
            Clock clock) {
        this.globalKey = apiKey == null ? new byte[0] : apiKey.getBytes(StandardCharsets.UTF_8);
        this.defaultMerchantId = defaultMerchantId;
        this.merchantKeys = merchantKeys;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return PROTECTED_PREFIXES.stream().noneMatch(prefix -> path.equals(prefix) || path.startsWith(prefix + "/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String provided = request.getHeader(HEADER_NAME);
        byte[] providedKey = provided == null ? new byte[0] : provided.getBytes(StandardCharsets.UTF_8);
        if (globalKey.length > 0 && MessageDigest.isEqual(globalKey, providedKey)) {
            request.setAttribute(MERCHANT_ATTRIBUTE, defaultMerchantId);
            filterChain.doFilter(request, response);
            return;
        }

        if (provided != null && !provided.isBlank()) {
            Optional<MerchantApiKeyRepository.KeyAuth> keyAuth =
                    merchantKeys.findActiveKey(ApiKeyHasher.sha256Hex(provided));
            if (keyAuth.isPresent()) {
                MerchantApiKeyRepository.KeyAuth key = keyAuth.get();
                if (!MERCHANT_STATUS_ACTIVE.equals(key.merchantStatus())) {
                    writeJson(response, HttpServletResponse.SC_FORBIDDEN, MERCHANT_SUSPENDED_BODY);
                    return;
                }
                if (key.expiresAt() != null && !key.expiresAt().isAfter(clock.instant())) {
                    writeJson(response, HttpServletResponse.SC_UNAUTHORIZED, EXPIRED_BODY);
                    return;
                }
                if (!isMerchantAllowed(request.getRequestURI())) {
                    writeJson(response, HttpServletResponse.SC_FORBIDDEN, FORBIDDEN_BODY);
                    return;
                }
                request.setAttribute(MERCHANT_ATTRIBUTE, key.merchantId());
                request.setAttribute(MERCHANT_KEY_ATTRIBUTE, Boolean.TRUE);
                if (key.rateLimitPerMinute() != null) {
                    request.setAttribute(MERCHANT_QUOTA_ATTRIBUTE, key.rateLimitPerMinute());
                }
                filterChain.doFilter(request, response);
                return;
            }
        }

        // 未配置全局密钥、未携带密钥且库中无 ACTIVE 商户密钥时保持开放模式；
        // 携带了密钥却未命中说明凭据无效（含已吊销），仍按 401 处理。
        boolean keyProvided = provided != null && !provided.isBlank();
        if (globalKey.length == 0 && !keyProvided && !merchantKeys.hasActiveKeys()) {
            filterChain.doFilter(request, response);
            return;
        }

        writeJson(response, HttpServletResponse.SC_UNAUTHORIZED, UNAUTHORIZED_BODY);
    }

    private static boolean isMerchantAllowed(String path) {
        return MERCHANT_ALLOWED_PREFIXES.stream()
                .anyMatch(prefix -> path.equals(prefix) || path.startsWith(prefix + "/"));
    }

    private static void writeJson(HttpServletResponse response, int status, String body) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json");
        response.getWriter().write(body);
    }
}
