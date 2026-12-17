package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.security.actuator-api-key=ops-secret",
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000"
        })
@AutoConfigureMetrics
@Testcontainers
class ActuatorSecurityIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private TestRestTemplate rest;

    @Test
    @DisplayName("健康检查不需要运维密钥")
    void healthRemainsPublic() {
        ResponseEntity<String> response = rest.getForEntity("/actuator/health", String.class);

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains("\"status\":\"UP\""));
    }

    @Test
    @DisplayName("Prometheus 缺少运维密钥返回 401")
    void prometheusRejectsMissingKey() {
        ResponseEntity<String> response = rest.getForEntity("/actuator/prometheus", String.class);

        assertEquals(401, response.getStatusCode().value());
        assertEquals("{\"message\":\"Actuator Key 缺失或无效\"}", response.getBody());
    }

    @Test
    @DisplayName("Metrics 拒绝错误的运维密钥")
    void metricsRejectsWrongKey() {
        ResponseEntity<String> response = requestWithKey("/actuator/metrics", "wrong");

        assertEquals(401, response.getStatusCode().value());
    }

    @Test
    @DisplayName("正确运维密钥可读取 Prometheus 指标")
    void prometheusAcceptsCorrectKey() {
        ResponseEntity<String> response = requestWithKey("/actuator/prometheus", "ops-secret");

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains("yichen_payments_total"));
    }

    @Test
    @DisplayName("HTTP Basic 密码为运维密钥时可读取指标，供 Prometheus 抓取")
    void prometheusAcceptsBasicAuthWithKeyAsPassword() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBasicAuth("prometheus", "ops-secret");

        ResponseEntity<String> response =
                rest.exchange("/actuator/prometheus", HttpMethod.GET, new HttpEntity<>(headers), String.class);

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains("yichen_payments_total"));
    }

    @Test
    @DisplayName("HTTP Basic 密码错误仍返回 401")
    void prometheusRejectsBasicAuthWithWrongPassword() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBasicAuth("prometheus", "wrong");

        ResponseEntity<String> response =
                rest.exchange("/actuator/prometheus", HttpMethod.GET, new HttpEntity<>(headers), String.class);

        assertEquals(401, response.getStatusCode().value());
    }

    private ResponseEntity<String> requestWithKey(String path, String key) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(ActuatorSecurityFilter.HEADER_NAME, key);
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }
}
