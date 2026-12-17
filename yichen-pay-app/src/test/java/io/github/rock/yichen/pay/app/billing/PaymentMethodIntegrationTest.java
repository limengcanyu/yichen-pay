package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"yichen.webhook.enabled=false", "yichen.refund.recovery-initial-delay-ms=3600000"})
@Testcontainers
class PaymentMethodIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant PERIOD_START = BASE.minus(10, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = BASE.plus(5, ChronoUnit.DAYS);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private SubscriptionApplicationService subscriptions;

    @Test
    @DisplayName("绑定支付方式后可按订阅查询，响应不含 token")
    void bindsAndListsWithoutToken() {
        String subscriptionId = newSubscription();

        String methodId = bind(subscriptionId, "tok_visa", "4242");
        assertTrue(methodId.startsWith("PM-"));

        ResponseEntity<String> response =
                rest.getForEntity("/api/subscriptions/" + subscriptionId + "/payment-methods", String.class);
        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains("\"last4\":\"4242\""));
        assertTrue(response.getBody().contains("\"status\":\"ACTIVE\""));
        assertFalse(response.getBody().contains("tok_visa"), "响应不得返回支付方式 token");
    }

    @Test
    @DisplayName("再次绑定替换旧方法，同一订阅只保留一个 ACTIVE")
    void rebindingRevokesPreviousMethod() {
        String subscriptionId = newSubscription();
        String first = bind(subscriptionId, "tok_visa", "4242");
        String second = bind(subscriptionId, "tok_master", "4444");

        List<Map<String, Object>> methods = listMethods(subscriptionId);

        assertEquals(2, methods.size());
        assertEquals(
                1,
                methods.stream().filter(m -> "ACTIVE".equals(m.get("status"))).count());
        assertEquals(second, activeId(methods));
        assertEquals("REVOKED", statusOf(methods, first));
    }

    @Test
    @DisplayName("解绑后订阅没有有效支付方式，重复解绑幂等")
    void revokeRemovesActiveMethod() {
        String subscriptionId = newSubscription();
        String methodId = bind(subscriptionId, "tok_visa", "4242");

        ResponseEntity<Void> first = rest.exchange(
                "/api/payment-methods/" + methodId, org.springframework.http.HttpMethod.DELETE, null, Void.class);
        assertEquals(204, first.getStatusCode().value());

        ResponseEntity<Void> second = rest.exchange(
                "/api/payment-methods/" + methodId, org.springframework.http.HttpMethod.DELETE, null, Void.class);
        assertEquals(204, second.getStatusCode().value());

        List<Map<String, Object>> methods = listMethods(subscriptionId);
        assertEquals("REVOKED", statusOf(methods, methodId));
        assertEquals(
                0,
                methods.stream().filter(m -> "ACTIVE".equals(m.get("status"))).count());
    }

    @Test
    @DisplayName("未注册渠道绑定返回 400")
    void rejectsUnregisteredProvider() {
        String subscriptionId = newSubscription();

        Map<String, Object> body = Map.of("provider", "alipay", "token", "tok_visa");
        ResponseEntity<Map> response =
                rest.postForEntity("/api/subscriptions/" + subscriptionId + "/payment-methods", body, Map.class);

        assertEquals(400, response.getStatusCode().value());
    }

    @Test
    @DisplayName("订阅不存在时绑定与查询返回 404")
    void rejectsUnknownSubscription() {
        Map<String, Object> body = Map.of("provider", "fake", "token", "tok_visa");
        ResponseEntity<Map> bindResponse =
                rest.postForEntity("/api/subscriptions/SUB-NONE/payment-methods", body, Map.class);
        assertEquals(404, bindResponse.getStatusCode().value());

        ResponseEntity<Map> listResponse = rest.getForEntity("/api/subscriptions/SUB-NONE/payment-methods", Map.class);
        assertEquals(404, listResponse.getStatusCode().value());
    }

    private String newSubscription() {
        return subscriptions.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(), "PRO", 9900, "CNY", PERIOD_START, PERIOD_END, TRIAL_END));
    }

    private String bind(String subscriptionId, String token, String last4) {
        Map<String, Object> body = Map.of(
                "provider", "fake", "token", token, "brand", "visa", "last4", last4, "expMonth", 12, "expYear", 2030);
        ResponseEntity<IdResponse> response =
                rest.postForEntity("/api/subscriptions/" + subscriptionId + "/payment-methods", body, IdResponse.class);
        assertEquals(201, response.getStatusCode().value());
        return response.getBody().id();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> listMethods(String subscriptionId) {
        ResponseEntity<List> response =
                rest.getForEntity("/api/subscriptions/" + subscriptionId + "/payment-methods", List.class);
        assertEquals(200, response.getStatusCode().value());
        return (List<Map<String, Object>>) response.getBody();
    }

    private static String activeId(List<Map<String, Object>> methods) {
        return methods.stream()
                .filter(m -> "ACTIVE".equals(m.get("status")))
                .findFirst()
                .map(m -> (String) m.get("id"))
                .orElseThrow();
    }

    private static String statusOf(List<Map<String, Object>> methods, String id) {
        return methods.stream()
                .filter(m -> id.equals(m.get("id")))
                .findFirst()
                .map(m -> (String) m.get("status"))
                .orElseThrow();
    }

    record IdResponse(String id) {}
}
