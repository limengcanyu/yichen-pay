package io.github.rock.yichen.pay.app.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.console.AuditAction;
import io.github.rock.yichen.pay.app.console.ConsoleAuditLogController;
import io.github.rock.yichen.pay.app.console.ConsoleAuthController;
import io.github.rock.yichen.pay.app.console.ConsoleBillingController;
import io.github.rock.yichen.pay.app.console.ConsoleLedgerController;
import io.github.rock.yichen.pay.app.console.ConsoleManualReviewController;
import io.github.rock.yichen.pay.app.console.ConsoleMerchantController;
import io.github.rock.yichen.pay.app.console.ConsoleOverviewController;
import io.github.rock.yichen.pay.app.console.ConsolePaymentQueryController;
import io.github.rock.yichen.pay.app.console.ConsolePlanController;
import io.github.rock.yichen.pay.app.console.ConsoleReconciliationController;
import io.github.rock.yichen.pay.app.console.ConsoleSettlementController;
import io.github.rock.yichen.pay.app.console.ConsoleSettlementMonthStatementController;
import io.github.rock.yichen.pay.app.console.ConsoleSettlementMonthlyController;
import io.github.rock.yichen.pay.app.console.ConsoleSettlementStatementController;
import io.github.rock.yichen.pay.app.console.ConsoleStatsController;
import io.github.rock.yichen.pay.app.console.ConsoleWebhookController;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * 校验 docs/openapi.yaml 与控制器映射（路径 + HTTP 方法）保持一致，防止接口契约漂移。
 */
class OpenApiContractTest {

    private static final Path SPEC = Path.of("..", "docs", "openapi.yaml");

    @Test
    @DisplayName("OpenAPI 文档可被解析且无校验告警")
    void specIsValid() {
        SwaggerParseResult result = parse();
        assertNotNull(result.getOpenAPI(), () -> "OpenAPI 解析失败: " + result.getMessages());
        assertTrue(result.getOpenAPI().getOpenapi().startsWith("3."));
        assertTrue(result.getMessages().isEmpty(), () -> "OpenAPI 校验告警: " + result.getMessages());
    }

    @Test
    @DisplayName("OpenAPI 路径与 HTTP 方法同控制器映射一一对应")
    void specOperationsMatchControllers() {
        OpenAPI api = parse().getOpenAPI();
        assertNotNull(api);

        Set<String> documented = new LinkedHashSet<>();
        api.getPaths().forEach((path, item) -> item.readOperationsMap()
                .forEach((method, operation) -> documented.add(method.name() + " " + normalize(path))));
        assertEquals(controllerOperations(), documented);
    }

    @Test
    @DisplayName("审计查询参数 action 的 enum 与 AuditAction 常量相等（ADR 0173）")
    void auditQueryActionEnumMatchesBackend() {
        OpenAPI api = parse().getOpenAPI();
        assertNotNull(api);

        var operation = api.getPaths().get("/api/console/audit-logs").getGet();
        var parameter = operation.getParameters().stream()
                .filter(p -> "action".equals(p.getName()) && "query".equals(p.getIn()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("契约里没有 action 查询参数"));
        // 同一个枚举在契约里出现两次（响应字段 + 查询参数），两处都要能溯源，否则分叉无人发现
        assertEquals("enum:AuditAction", parameter.getSchema().getExtensions().get("x-enum-source"));
        assertEquals(
                Arrays.stream(AuditAction.values())
                        .map(Enum::name)
                        .collect(Collectors.toCollection(LinkedHashSet::new)),
                new LinkedHashSet<>(parameter.getSchema().getEnum()),
                "查询参数 action 的 enum 必须等于后端 AuditAction 常量");
    }

    private static SwaggerParseResult parse() {
        assertTrue(Files.exists(SPEC), "缺少契约文件: " + SPEC.toAbsolutePath());
        ParseOptions options = new ParseOptions();
        options.setResolve(true);
        return new OpenAPIV3Parser().readLocation(SPEC.toString(), null, options);
    }

    private static Set<String> controllerOperations() {
        Set<String> operations = new LinkedHashSet<>();
        for (Class<?> controller : List.of(
                PaymentController.class,
                NotificationController.class,
                ReconciliationController.class,
                DevPaymentController.class,
                SubscriptionController.class,
                InvoiceController.class,
                PaymentMethodController.class,
                PlanController.class,
                ConsoleBillingController.class,
                ConsolePlanController.class,
                ConsoleAuthController.class,
                ConsolePaymentQueryController.class,
                ConsoleManualReviewController.class,
                ConsoleLedgerController.class,
                ConsoleReconciliationController.class,
                ConsoleStatsController.class,
                ConsoleMerchantController.class,
                ConsoleWebhookController.class,
                ConsoleAuditLogController.class,
                ConsoleSettlementController.class,
                ConsoleSettlementMonthlyController.class,
                ConsoleSettlementMonthStatementController.class,
                ConsoleSettlementStatementController.class,
                ConsoleOverviewController.class)) {
            String base = "";
            RequestMapping root = controller.getAnnotation(RequestMapping.class);
            if (root != null && root.value().length > 0) {
                base = root.value()[0];
            }
            for (Method method : controller.getDeclaredMethods()) {
                String httpMethod = httpMethod(method);
                if (httpMethod == null) {
                    continue;
                }
                for (String mapping : mappings(method)) {
                    operations.add(httpMethod + " " + normalize(base + mapping));
                }
            }
        }
        return operations;
    }

    private static String httpMethod(Method method) {
        if (method.getAnnotation(GetMapping.class) != null) {
            return "GET";
        }
        if (method.getAnnotation(PostMapping.class) != null) {
            return "POST";
        }
        if (method.getAnnotation(PutMapping.class) != null) {
            return "PUT";
        }
        if (method.getAnnotation(DeleteMapping.class) != null) {
            return "DELETE";
        }
        if (method.getAnnotation(PatchMapping.class) != null) {
            return "PATCH";
        }
        return method.getAnnotation(RequestMapping.class) != null ? "ANY" : null;
    }

    private static List<String> mappings(Method method) {
        GetMapping get = method.getAnnotation(GetMapping.class);
        if (get != null) {
            return values(get.value());
        }
        PostMapping post = method.getAnnotation(PostMapping.class);
        if (post != null) {
            return values(post.value());
        }
        PutMapping put = method.getAnnotation(PutMapping.class);
        if (put != null) {
            return values(put.value());
        }
        DeleteMapping delete = method.getAnnotation(DeleteMapping.class);
        if (delete != null) {
            return values(delete.value());
        }
        PatchMapping patch = method.getAnnotation(PatchMapping.class);
        if (patch != null) {
            return values(patch.value());
        }
        RequestMapping request = method.getAnnotation(RequestMapping.class);
        if (request != null) {
            return values(request.value());
        }
        return List.of();
    }

    /** 注解未显式写路径时返回空前缀，与类级路径拼接。 */
    private static List<String> values(String[] paths) {
        return paths.length == 0 ? List.of("") : List.of(paths);
    }

    private static String normalize(String path) {
        return path.replaceAll("\\{[^}]+}", "{}").replaceAll("/+", "/").replaceAll("(.)/$", "$1");
    }
}
