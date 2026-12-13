package io.github.rock.yichen.pay.app.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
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

    public ActuatorSecurityFilter(@Value("${yichen.security.actuator-api-key:}") String apiKey) {
        this.expectedKey = apiKey == null ? new byte[0] : apiKey.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (expectedKey.length == 0) {
            return true;
        }
        String path = request.getRequestURI();
        if (path.equals("/actuator/health") || path.startsWith("/actuator/health/")) {
            return true;
        }
        return !path.equals("/actuator") && !path.startsWith("/actuator/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String provided = request.getHeader(HEADER_NAME);
        byte[] providedKey = provided == null ? new byte[0] : provided.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expectedKey, providedKey)) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType("application/json");
            response.getWriter().write("{\"message\":\"Actuator Key 缺失或无效\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }
}
