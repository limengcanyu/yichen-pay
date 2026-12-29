package io.github.rock.yichen.pay.app.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** 使用独立运维密钥保护 Actuator，健康检查保持公开。 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 40)
public class ActuatorSecurityFilter extends OncePerRequestFilter {

    public static final String HEADER_NAME = "X-Actuator-Key";

    /** 运维密钥字节；为空表示不启用 Actuator 鉴权。 */
    private final byte[] expectedKey;

    /** Actuator 的对外路径（ADR 0199）；不再硬编码 `/actuator`，改 base-path 时保护不会静默失效。 */
    private final ActuatorPaths actuatorPaths;

    public ActuatorSecurityFilter(
            @Value("${yichen.security.actuator-api-key:}") String apiKey, ActuatorPaths actuatorPaths) {
        this.expectedKey = apiKey == null ? new byte[0] : apiKey.getBytes(StandardCharsets.UTF_8);
        this.actuatorPaths = actuatorPaths;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (expectedKey.length == 0) {
            return true;
        }
        String path = RequestPaths.path(request);
        if (actuatorPaths.isHealth(path)) {
            return true;
        }
        return !actuatorPaths.matches(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        byte[] providedKey = resolveProvidedKey(request).getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expectedKey, providedKey)) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType("application/json");
            response.getWriter().write("{\"message\":\"Actuator Key 缺失或无效\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }

    /**
     * 优先读 {@code X-Actuator-Key}；同时接受 HTTP Basic，密码即运维密钥，用户名忽略。
     * Prometheus 的抓取配置不支持自定义请求头，只能通过 {@code basic_auth} 携带密钥。
     */
    private String resolveProvidedKey(HttpServletRequest request) {
        String header = request.getHeader(HEADER_NAME);
        if (header != null && !header.isEmpty()) {
            return header;
        }
        String authorization = request.getHeader("Authorization");
        if (authorization == null || !authorization.regionMatches(true, 0, "Basic ", 0, 6)) {
            return "";
        }
        try {
            String decoded = new String(
                    Base64.getDecoder().decode(authorization.substring(6).trim()), StandardCharsets.UTF_8);
            int separator = decoded.indexOf(':');
            return separator < 0 ? "" : decoded.substring(separator + 1);
        } catch (IllegalArgumentException ex) {
            return "";
        }
    }
}
