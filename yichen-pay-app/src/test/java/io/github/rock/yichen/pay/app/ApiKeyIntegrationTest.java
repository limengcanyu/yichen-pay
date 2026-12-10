package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.security.ApiKeyFilter;
import io.github.rock.yichen.pay.core.money.Money;
import java.util.Currency;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.security.api-key=test-secret",
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000"
        })
@Testcontainers
class ApiKeyIntegrationTest {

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

    @Autowired
    private PaymentApplicationService service;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("真实 HTTP 请求缺少 API Key 时被过滤器拦截")
    void protectedEndpointRejectsMissingKey() {
        ResponseEntity<String> response = rest.getForEntity("/api/payments/PO-missing", String.class);

        assertEquals(401, response.getStatusCode().value());
        assertEquals("{\"message\":\"API Key 缺失或无效\"}", response.getBody());
    }

    @Test
    @DisplayName("真实 HTTP 请求携带正确 API Key 时创建支付成功")
    void protectedEndpointAcceptsCorrectKey() {
        HttpHeaders headers = jsonHeaders();
        headers.set(ApiKeyFilter.HEADER_NAME, "test-secret");

        ResponseEntity<String> response =
                rest.postForEntity("/api/payments", new HttpEntity<>(createBody(), headers), String.class);

        assertEquals(201, response.getStatusCode().value());
        assertTrue(response.getBody().contains("\"id\":\"PO-"));

        String paymentId = response.getBody().replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
        String merchantId = jdbc.sql("SELECT merchant_id FROM payment_order WHERE id = :id")
                .param("id", paymentId)
                .query(String.class)
                .single();
        assertEquals("MRC-DEFAULT", merchantId);
    }

    @Test
    @DisplayName("渠道通知不携带 API Key 也能正常推进支付状态")
    void notificationRemainsPublic() {
        String id = service.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, unique("M"), Money.ofMinor(1_000, Currency.getInstance("CNY")), "测试", unique("IDEM")));
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

        ResponseEntity<String> response = rest.postForEntity(
                "/api/notifications/fake",
                new HttpEntity<>("orderNo=" + id + "&status=SUCCEEDED", headers),
                String.class);

        assertEquals(200, response.getStatusCode().value());
        assertEquals("SUCCEEDED", service.queryPayment(id).status());
    }

    @Test
    @DisplayName("健康检查在开启鉴权后仍可访问")
    void healthRemainsPublic() {
        ResponseEntity<String> response = rest.getForEntity("/actuator/health", String.class);

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains("\"status\":\"UP\""));
    }

    private static HttpHeaders jsonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    private static String createBody() {
        return "{\"merchantOrderNo\":\"" + unique("M")
                + "\",\"amountMinor\":1000,\"currency\":\"CNY\",\"subject\":\"测试\",\"idempotencyKey\":\""
                + unique("IDEM") + "\"}";
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}
