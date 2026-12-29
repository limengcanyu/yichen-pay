package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.security.ActuatorSecurityFilter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * base-path 真被改成 {@code /manage} 时，四件事必须一起跟着走（ADR 0199）：
 * 健康检查在新地址可读、旧地址 404 且不是 {@code index.html}、运维密钥保护仍然生效、
 * Prometheus 抓取路径拿到纯文本而不是前端页面。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "management.endpoints.web.base-path=/manage",
            "yichen.security.actuator-api-key=ops-secret",
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000"
        })
@AutoConfigureMetrics
class ActuatorBasePathIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private TestRestTemplate rest;

    @Test
    @DisplayName("健康检查随 base-path 迁到 /manage/health")
    void healthFollowsBasePath() {
        ResponseEntity<String> response = rest.getForEntity("/manage/health", String.class);

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains("\"status\":\"UP\""));
    }

    @Test
    @DisplayName("旧地址 /actuator/health 不再存在，且不能被 SPA 回退成 index.html")
    void oldActuatorPathIsGone() {
        ResponseEntity<String> response = rest.getForEntity("/actuator/health", String.class);

        assertEquals(404, response.getStatusCode().value());
        String contentType = response.getHeaders().getFirst("Content-Type");
        assertTrue(contentType == null || !contentType.contains("text/html"), "旧路径不能回退成前端页面");
    }

    @Test
    @DisplayName("运维密钥保护跟着 base-path 走：/manage/prometheus 无密钥 401")
    void prometheusStaysProtectedUnderNewBasePath() {
        ResponseEntity<String> response = rest.getForEntity("/manage/prometheus", String.class);

        assertEquals(401, response.getStatusCode().value());
        assertEquals("{\"message\":\"Actuator Key 缺失或无效\"}", response.getBody());
    }

    @Test
    @DisplayName("带运维密钥读 /manage/prometheus 拿到纯文本指标，不是前端页面")
    void prometheusReadableUnderNewBasePath() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(ActuatorSecurityFilter.HEADER_NAME, "ops-secret");

        ResponseEntity<String> response =
                rest.exchange("/manage/prometheus", HttpMethod.GET, new HttpEntity<>(headers), String.class);

        assertEquals(200, response.getStatusCode().value());
        String contentType = response.getHeaders().getFirst("Content-Type");
        assertTrue(contentType != null && contentType.startsWith("text/plain"), "实际: " + contentType);
        assertTrue(response.getBody().contains("yichen_payments_total"));
        assertFalse(response.getBody().contains("<div id=\"app\""), "不能被 SPA 回退成 index.html");
    }

    @Test
    @DisplayName("旧地址 /actuator/prometheus 既不受保护也不存在（避免裸奔成 200）")
    void oldPrometheusPathIsNotServed() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(ActuatorSecurityFilter.HEADER_NAME, "ops-secret");

        ResponseEntity<String> response =
                rest.exchange("/actuator/prometheus", HttpMethod.GET, new HttpEntity<>(headers), String.class);

        assertEquals(404, response.getStatusCode().value());
    }
}
