package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.security.ActuatorPaths;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.resource.PathResourceResolver;

/**
 * 控制台 History 路由的资源解析器。
 *
 * <p>命中真实静态资源时原样返回；未命中且看起来是前端路由（无扩展名、非开放接口）时回退
 * {@code index.html}，交给 vue-router 处理。开放接口与 Actuator 路径保持 404，避免把
 * 不存在的 API 误报为 200。</p>
 */
class SpaFallbackResourceResolver extends PathResourceResolver {

    static final String INDEX_PAGE = "index.html";

    /**
     * 由后端控制器负责的固定前缀（ADR 0199）：只有 {@code api/} 是静态的，Actuator 的前缀随
     * {@code management.endpoints.web.base-path} 走，由 {@link #backendPrefixes()} 动态拼上。
     */
    private static final String API_PREFIX = "api/";

    private final ActuatorPaths actuatorPaths;

    SpaFallbackResourceResolver(ActuatorPaths actuatorPaths) {
        this.actuatorPaths = actuatorPaths;
    }

    /**
     * 后端负责的前缀集合：固定前缀 + Actuator 当前 base-path + Actuator 的历史默认前缀。
     * <p>
     * 历史默认前缀永远算后端路径：base-path 改成 {@code /manage} 之后，{@code /actuator/health}
     * 必须稳定 404，而不是被回退成 {@code index.html} 返回 200——后者会让只判状态码的探针
     * （compose 的 {@code curl -f}、Prometheus 抓取）误以为「服务活着但内容不对」。
     */
    private List<String> backendPrefixes() {
        Set<String> prefixes = new LinkedHashSet<>();
        prefixes.add(API_PREFIX);
        prefixes.add(actuatorPaths.spaPrefix());
        prefixes.add(ActuatorPaths.DEFAULT_SPA_PREFIX);
        return List.copyOf(prefixes);
    }

    @Override
    protected Resource getResource(String resourcePath, Resource location) throws IOException {
        if (resourcePath != null && !resourcePath.isEmpty() && !resourcePath.endsWith("/")) {
            Resource direct = super.getResource(resourcePath, location);
            if (direct != null) {
                return direct;
            }
        }
        if (!isConsoleRoute(resourcePath)) {
            return null;
        }
        return super.getResource(INDEX_PAGE, location);
    }

    /** 判断请求是否可以交给前端路由；静态资源以扩展名区分，缺失即 404。 */
    boolean isConsoleRoute(String resourcePath) {
        if (resourcePath == null || resourcePath.isEmpty() || "/".equals(resourcePath)) {
            return true;
        }
        for (String prefix : backendPrefixes()) {
            String bare = prefix.substring(0, prefix.length() - 1);
            if (resourcePath.equals(bare) || resourcePath.startsWith(prefix)) {
                return false;
            }
        }
        return !resourcePath.contains(".");
    }
}
