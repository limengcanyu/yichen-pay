package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * 应用挂在 {@code /pay} 前缀下时，四处自研守卫必须仍然生效（ADR 0202）。
 * <p>
 * {@code HttpServletRequest#getRequestURI()} 返回**含 context-path** 的路径，Spring Security 的
 * {@code requestMatchers} 用的是 servletPath 域（不含 context-path）。四个自研过滤器此前都按
 * {@code getRequestURI()} 判前缀：context-path 一非空，前缀全部判不中，{@code shouldNotFilter}
 * 返回 {@code true} 直接跳过——开放 API 的 API Key 鉴权、IP 限流、商户配额、Actuator 运维密钥保护
 * **同时静默关闭**，而 Security 那侧 {@code anyRequest().permitAll()} 本来就不管 {@code /api/**}。
 * <p>
 * 本类用真实容器把 context-path 设成 {@code /pay}，从外部打带前缀的地址验证这四层还在。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "server.servlet.context-path=/pay",
            "yichen.security.api-key=test-api-key",
            "yichen.security.actuator-api-key=ops-secret",
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000"
        })
@AutoConfigureMetrics
class ContextPathScopeIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private TestRestTemplate rest;

    @LocalServerPort
    private int port;

    /**
     * 必须用绝对地址：{@code TestRestTemplate} 的 rootUri 已经把 context-path 拼进去了
     * （{@code http://localhost:port/pay}），再传 {@code /pay/...} 会变成 {@code /pay/pay/...} 被 SPA 回退成 200。
     */
    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    @Test
    @DisplayName("开放 API 的 API Key 鉴权跟着 context-path 走：无 Key 打 /pay/api/payments 必须 401")
    void apiKeyGuardSurvivesContextPath() {
        ResponseEntity<String> response = rest.getForEntity(url("/pay/api/payments/PO-CONTEXT-1"), String.class);

        assertEquals(401, response.getStatusCode().value(), "前缀变了以后 API Key 鉴权不能静默跳过");
    }

    @Test
    @DisplayName("未受保护的前缀照旧放行：/pay/api/notifications 不该被 API Key 拦成 401")
    void publicPrefixStaysPublicUnderContextPath() {
        ResponseEntity<String> response = rest.getForEntity(url("/pay/api/notifications/none"), String.class);

        assertNotEquals(401, response.getStatusCode().value(), "渠道通知由适配器验签，不该被 API Key 拦");
    }

    @Test
    @DisplayName("Actuator 运维密钥保护跟着 context-path 走：/pay/actuator/prometheus 无密钥 401")
    void actuatorGuardSurvivesContextPath() {
        ResponseEntity<String> response = rest.getForEntity(url("/pay/actuator/prometheus"), String.class);

        assertEquals(401, response.getStatusCode().value(), "前缀变了以后运维密钥保护不能静默跳过");
    }

    @Test
    @DisplayName("健康检查豁免同样跟着 context-path 走：/pay/actuator/health 无密钥 200")
    void healthExemptionSurvivesContextPath() {
        ResponseEntity<String> response = rest.getForEntity(url("/pay/actuator/health"), String.class);

        assertEquals(200, response.getStatusCode().value());
    }

    @Test
    @DisplayName("带正确运维密钥仍能读指标（证明 401 不是「一律拒绝」）")
    void actuatorKeyStillWorksUnderContextPath() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Actuator-Key", "ops-secret");
        ResponseEntity<String> response =
                rest.exchange(url("/pay/actuator/prometheus"), HttpMethod.GET, new HttpEntity<>(headers), String.class);

        assertEquals(200, response.getStatusCode().value());
    }
}
