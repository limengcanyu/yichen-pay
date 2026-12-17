package io.github.rock.yichen.pay.app.console;

import java.io.IOException;
import java.util.List;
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
    /** 由后端控制器负责的路径前缀，缺失时必须保持 404。 */
    private static final List<String> BACKEND_PREFIXES = List.of("api/", "actuator/");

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
    static boolean isConsoleRoute(String resourcePath) {
        if (resourcePath == null || resourcePath.isEmpty() || "/".equals(resourcePath)) {
            return true;
        }
        for (String prefix : BACKEND_PREFIXES) {
            String bare = prefix.substring(0, prefix.length() - 1);
            if (resourcePath.equals(bare) || resourcePath.startsWith(prefix)) {
                return false;
            }
        }
        return !resourcePath.contains(".");
    }
}
