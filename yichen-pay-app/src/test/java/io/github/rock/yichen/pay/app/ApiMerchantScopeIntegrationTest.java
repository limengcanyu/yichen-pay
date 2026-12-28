package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.console.ConsoleAdminRepository;
import io.github.rock.yichen.pay.app.console.MerchantApiKeyRepository;
import io.github.rock.yichen.pay.app.security.ApiKeyFilter;
import io.github.rock.yichen.pay.app.security.ApiKeyHasher;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 开放 API 的商户范围口径（ADR 0197）：平台全局密钥不受限，商户密钥只看本商户。
 * <p>
 * M149 之前 `PaymentController` 直接把 `MERCHANT_ATTRIBUTE` 当范围传下去，而平台密钥也会被写入默认商户，
 * 于是平台密钥查别家商户的支付单会拿到 404——权限反转且静默。这里用运行时断言把口径钉住。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.security.api-key=platform-test-key",
            "yichen.dev-endpoints-enabled=true",
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000"
        })
class ApiMerchantScopeIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String PLATFORM_KEY = "platform-test-key";
    private static final String DEFAULT_MERCHANT = "MRC-DEFAULT";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private MerchantApiKeyRepository apiKeys;

    @Autowired
    private ConsoleAdminRepository adminRepository;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("平台密钥能查任意商户的支付单，商户密钥只能查本商户")
    void platformKeyReadsAnyMerchantPayment() {
        String owner = createMerchant();
        String other = createMerchant();
        String ownerKey = createKey(owner);
        String otherKey = createKey(other);
        String paymentId = createPayment(ownerKey);

        assertEquals(
                200,
                get("/api/payments/" + paymentId, PLATFORM_KEY).getStatusCode().value());
        assertEquals(
                200, get("/api/payments/" + paymentId, ownerKey).getStatusCode().value());
        assertEquals(
                404, get("/api/payments/" + paymentId, otherKey).getStatusCode().value());
    }

    @Test
    @DisplayName("平台密钥能退款与关单别家商户的支付单，商户密钥越权按不存在处理")
    void platformKeyRefundsAndClosesAnyMerchantPayment() {
        String owner = createMerchant();
        String other = createMerchant();
        String ownerKey = createKey(owner);
        String otherKey = createKey(other);
        String refundable = createPayment(ownerKey);
        String closable = createPayment(ownerKey);
        // 退款只对已支付的单成立，先用 dev 端点把渠道侧置为成功
        assertEquals(
                200,
                rest.postForEntity(
                                "/api/dev/payments/" + refundable + "/pay",
                                new HttpEntity<>(jsonHeaders(PLATFORM_KEY)),
                                String.class)
                        .getStatusCode()
                        .value());

        assertEquals(
                201,
                rest.postForEntity(
                                "/api/payments/" + refundable + "/refunds",
                                new HttpEntity<>(refundBody(), jsonHeaders(PLATFORM_KEY)),
                                String.class)
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                rest.postForEntity(
                                "/api/payments/" + closable + "/refunds",
                                new HttpEntity<>(refundBody(), jsonHeaders(otherKey)),
                                String.class)
                        .getStatusCode()
                        .value());

        assertEquals(
                200,
                rest.postForEntity(
                                "/api/payments/" + closable + "/close",
                                new HttpEntity<>("", jsonHeaders(PLATFORM_KEY)),
                                String.class)
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("平台密钥建单落默认商户，商户密钥建单落本商户")
    void createUsesSameScopeRule() {
        String byPlatform =
                extractId(post("/api/payments", PLATFORM_KEY, paymentBody()).getBody());
        assertEquals(DEFAULT_MERCHANT, merchantOf(byPlatform));

        String merchant = createMerchant();
        String byMerchant = extractId(
                post("/api/payments", createKey(merchant), paymentBody()).getBody());
        assertEquals(merchant, merchantOf(byMerchant));

        assertTrue(get("/api/payments/" + byPlatform, PLATFORM_KEY).getBody().contains(byPlatform), "平台密钥建的支付单应能自己查回来");
    }

    private String createMerchant() {
        String id = "MRC-" + UUID.randomUUID().toString().replace("-", "");
        assertTrue(adminRepository.insertMerchant(id, "code-" + id.toLowerCase(), "范围测试商户"));
        return id;
    }

    private String createKey(String merchantId) {
        String plaintext = ApiKeyHasher.generate();
        assertTrue(apiKeys.insert(
                "KEY-" + UUID.randomUUID().toString().replace("-", ""),
                merchantId,
                "范围测试密钥",
                ApiKeyHasher.prefix(plaintext),
                ApiKeyHasher.sha256Hex(plaintext),
                Instant.now(),
                null));
        return plaintext;
    }

    private String createPayment(String key) {
        ResponseEntity<String> response = post("/api/payments", key, paymentBody());
        assertEquals(201, response.getStatusCode().value());
        return extractId(response.getBody());
    }

    private String merchantOf(String paymentOrderId) {
        return jdbc.sql("SELECT merchant_id FROM payment_order WHERE id = :id")
                .param("id", paymentOrderId)
                .query(String.class)
                .single();
    }

    private ResponseEntity<String> get(String path, String key) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(jsonHeaders(key)), String.class);
    }

    private ResponseEntity<String> post(String path, String key, String body) {
        return rest.postForEntity(path, new HttpEntity<>(body, jsonHeaders(key)), String.class);
    }

    private static String paymentBody() {
        return "{\"merchantOrderNo\":\"M-" + UUID.randomUUID()
                + "\",\"amountMinor\":1000,\"currency\":\"CNY\",\"subject\":\"测试\",\"idempotencyKey\":\""
                + UUID.randomUUID() + "\"}";
    }

    private static String refundBody() {
        return "{\"amountMinor\":500,\"currency\":\"CNY\",\"idempotencyKey\":\"" + UUID.randomUUID()
                + "\",\"reason\":\"范围测试退款\"}";
    }

    private static HttpHeaders jsonHeaders(String apiKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(ApiKeyFilter.HEADER_NAME, apiKey);
        return headers;
    }

    private static String extractId(String body) {
        return body.replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
    }
}
