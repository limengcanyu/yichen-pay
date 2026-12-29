package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.security.ActuatorPaths;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 控制台静态资源与前端路由回退。
 *
 * <p>原先由 {@code ConsoleSpaController} 手写路由清单，新增页面忘记同步就会刷新 404；
 * 这里把回退规则收敛到 {@link SpaFallbackResourceResolver}，前端增删页面无需改后端。</p>
 */
@Configuration
public class ConsoleWebConfig implements WebMvcConfigurer {

    private static final String STATIC_LOCATION = "classpath:/static/";

    private final ActuatorPaths actuatorPaths;

    public ConsoleWebConfig(ActuatorPaths actuatorPaths) {
        this.actuatorPaths = actuatorPaths;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/**")
                .addResourceLocations(STATIC_LOCATION)
                .resourceChain(true)
                .addResolver(new SpaFallbackResourceResolver(actuatorPaths));
    }
}
