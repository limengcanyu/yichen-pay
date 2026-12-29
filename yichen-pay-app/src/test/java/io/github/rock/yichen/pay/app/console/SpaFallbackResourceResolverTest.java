package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.security.ActuatorPaths;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;

class SpaFallbackResourceResolverTest {

    private static final String INDEX_HTML = "<!doctype html><div id=\"app\"></div>";

    @TempDir
    Path staticRoot;

    private final SpaFallbackResourceResolver resolver =
            new SpaFallbackResourceResolver(new ActuatorPaths("/actuator"));
    private Resource location;

    @BeforeEach
    void setUp() throws IOException {
        Files.writeString(staticRoot.resolve(SpaFallbackResourceResolver.INDEX_PAGE), INDEX_HTML);
        Files.createDirectories(staticRoot.resolve("assets"));
        Files.writeString(staticRoot.resolve("assets/app.js"), "console.log('yichen')");
        location = new FileSystemResource(staticRoot + "/");
    }

    @Test
    @DisplayName("控制台深链全部回退到 index.html")
    void fallsBackToIndexForConsoleRoutes() throws IOException {
        List<String> routes =
                List.of("", "api-keys", "webhooks", "audit-logs", "payments", "payments/PO-1", "reconciliation/RB-1");

        for (String route : routes) {
            Resource resource = resolver.getResource(route, location);

            assertNotNull(resource, "控制台路由应回退到 index.html: " + route);
            assertEquals(INDEX_HTML, resource.getContentAsString(StandardCharsets.UTF_8), "回退内容不一致: " + route);
        }
    }

    @Test
    @DisplayName("已存在的静态资源直接返回，不经过回退")
    void servesExistingAsset() throws IOException {
        Resource resource = resolver.getResource("assets/app.js", location);

        assertNotNull(resource);
        assertEquals("console.log('yichen')", resource.getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("缺失的静态资源保持 404，不回退 index.html")
    void missingAssetIsNotRewritten() throws IOException {
        assertNull(resolver.getResource("assets/missing.js", location));
    }

    @Test
    @DisplayName("开放接口与 Actuator 路径不回退")
    void backendPathsAreNotRewritten() throws IOException {
        List<String> paths =
                List.of("api", "api/payments", "api/console/unknown-route", "actuator", "actuator/prometheus");

        for (String path : paths) {
            assertNull(resolver.getResource(path, location), "后端路径不应回退: " + path);
        }
    }

    @Test
    @DisplayName("带扩展名的未知路径按静态资源处理")
    void dottedPathIsTreatedAsAsset() {
        assertFalse(resolver.isConsoleRoute("robots.txt"));
        assertFalse(resolver.isConsoleRoute("old-page.html"));
        assertTrue(resolver.isConsoleRoute("payments/PO-1"));
    }

    @Test
    @DisplayName("base-path 改了，SPA 回退跟着改（ADR 0199）")
    void backendPrefixFollowsActuatorBasePath() throws IOException {
        SpaFallbackResourceResolver moved = new SpaFallbackResourceResolver(new ActuatorPaths("/manage"));

        for (String path : List.of("manage", "manage/prometheus", "api/payments")) {
            assertNull(moved.getResource(path, location), "后端路径不应回退: " + path);
        }
        assertNull(moved.getResource("actuator/prometheus", location), "旧前缀也必须保持 404，不能变成 200 的 index.html");
        assertNotNull(moved.getResource("manage-archive", location), "按路径段匹配，不能误伤 manage-archive");
    }
}
