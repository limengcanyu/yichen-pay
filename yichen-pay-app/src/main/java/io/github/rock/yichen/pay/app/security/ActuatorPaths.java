package io.github.rock.yichen.pay.app.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Actuator 的对外路径（ADR 0199）。
 * <p>
 * {@code /actuator} 这个前缀原先硬编码在九处：{@link ActuatorSecurityFilter} 判「这条请求是不是
 * Actuator」、{@code ConsoleSecurityConfig} 的 CSRF 放行与 health 的 {@code permitAll}、
 * {@code SpaFallbackResourceResolver} 的「保持 404」清单，外加 compose healthcheck、Prometheus
 * {@code metrics_path}、{@code smoke.sh}、{@code e2e.sh} 四处部署工件。而
 * {@code management.endpoints.web.base-path} 从来没在 yml 里写过，靠 Spring 默认值活着。
 * <p>
 * 一旦运维把 base-path 改成 {@code /manage}：运维密钥保护直接失效（过滤器判的是
 * {@code /actuator/} 前缀）、{@code /manage/prometheus} 会被 SPA 回退成 {@code index.html}、
 * 容器 healthcheck 打 404 变 unhealthy、Prometheus 抓不到。全部静默，{@code ./mvnw verify} 仍全绿。
 * <p>
 * 所以路径只从同一个配置键读一次，其余全部派生。
 */
@Component
public class ActuatorPaths {

    /** yml 未声明时的默认值，与 {@code ActuatorPaths} 的 {@code @Value} 默认值必须一致。 */
    public static final String DEFAULT_BASE_PATH = "/actuator";

    /** {@link #DEFAULT_BASE_PATH} 的 SPA 前缀形态，供「旧地址永远 404」使用。 */
    public static final String DEFAULT_SPA_PREFIX = "actuator/";

    private final String basePath;

    public ActuatorPaths(@Value("${management.endpoints.web.base-path:/actuator}") String basePath) {
        this.basePath = normalize(basePath);
    }

    /** 规范化后的 base-path，如 {@code /actuator} 或 {@code /manage}。 */
    public String base() {
        return basePath;
    }

    /** 健康检查的完整路径，如 {@code /actuator/health}。 */
    public String health() {
        return basePath + "/health";
    }

    /**
     * 是否健康检查路径（按路径段匹配：{@code /actuator/healthcheck} 不算）。
     */
    public boolean isHealth(String path) {
        return matches(health(), path);
    }

    /** 是否落在 Actuator 之下（含 base 本身）。 */
    public boolean matches(String path) {
        return matches(basePath, path);
    }

    /** 给 SPA 回退判前缀用：去掉前导斜杠并补一个尾斜杠，如 {@code actuator/}。 */
    public String spaPrefix() {
        return basePath.substring(1) + "/";
    }

    private static boolean matches(String prefix, String path) {
        return path != null && (path.equals(prefix) || path.startsWith(prefix + "/"));
    }

    private static String normalize(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty() || "/".equals(value)) {
            return DEFAULT_BASE_PATH;
        }
        if (!value.startsWith("/")) {
            value = "/" + value;
        }
        while (value.length() > 1 && value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }
}
