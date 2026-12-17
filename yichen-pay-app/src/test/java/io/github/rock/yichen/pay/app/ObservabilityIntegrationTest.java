package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.core.money.Money;
import java.util.Currency;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Spring Boot 测试默认关闭指标导出，{@link AutoConfigureMetrics} 打开后才能验证 Prometheus 端点。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"yichen.webhook.enabled=false", "yichen.refund.recovery-initial-delay-ms=3600000"})
@AutoConfigureMetrics
@Testcontainers
class ObservabilityIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Currency CNY = Currency.getInstance("CNY");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private PaymentApplicationService service;

    @Test
    @DisplayName("健康检查暴露数据库组件且整体为 UP")
    void healthEndpointReportsUp() {
        ResponseEntity<String> response = rest.getForEntity("/actuator/health", String.class);

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains("\"status\":\"UP\""));
    }

    @Test
    @DisplayName("Prometheus 端点暴露支付与 Outbox 业务指标")
    void prometheusExposesBusinessMetrics() {
        String paymentId = service.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, unique("M"), Money.ofMinor(1_000, CNY), "测试订单", unique("IDEM")));
        service.handleNotification("fake", "orderNo=" + paymentId + "&status=SUCCEEDED", Map.of());

        ResponseEntity<String> response = rest.getForEntity("/actuator/prometheus", String.class);

        assertEquals(200, response.getStatusCode().value());
        String body = response.getBody();
        assertTrue(body.contains("yichen_payments_total"));
        assertTrue(body.contains("result=\"created\""));
        assertTrue(body.contains("result=\"succeeded\""));
        assertTrue(body.contains("yichen_outbox_events"));
        assertTrue(body.contains("status=\"PENDING\""));
        assertTrue(body.contains("yichen_outbox_oldest_pending_seconds"));
        assertTrue(body.contains("yichen_webhook_enabled"));
    }

    private String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}
