package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 多商户 API Key 端到端验证：密钥归属、跨商户隔离、路径限制与吊销。
 * 未配置全局密钥，鉴权开启完全依赖库中的 ACTIVE 商户密钥。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.security.api-key=",
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000"
        })
@Testcontainers
class MerchantApiKeyIntegrationTest {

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
    private MerchantApiKeyRepository apiKeys;

    @Autowired
    private ConsoleAdminRepository adminRepository;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("商户密钥创建的支付单归属签发商户")
    void paymentBelongsToKeyOwner() {
        String merchantId = createMerchant();
        String key = createKey(merchantId);

        ResponseEntity<String> response = createPayment(key, unique("M"), unique("IDEM"));

        assertEquals(201, response.getStatusCode().value());
        assertEquals(merchantId, merchantOf(extractId(response.getBody())));
    }

    @Test
    @DisplayName("跨商户查询与退款按不存在处理")
    void crossMerchantAccessReturnsNotFound() {
        String owner = createMerchant();
        String other = createMerchant();
        String ownerKey = createKey(owner);
        String otherKey = createKey(other);
        String paymentId =
                extractId(createPayment(ownerKey, unique("M"), unique("IDEM")).getBody());

        ResponseEntity<String> query = rest.exchange(
                "/api/payments/" + paymentId, HttpMethod.GET, new HttpEntity<>(jsonHeaders(otherKey)), String.class);
        assertEquals(404, query.getStatusCode().value());

        ResponseEntity<String> refund = rest.postForEntity(
                "/api/payments/" + paymentId + "/refunds",
                new HttpEntity<>(refundBody(), jsonHeaders(otherKey)),
                String.class);
        assertEquals(404, refund.getStatusCode().value());
    }

    @Test
    @DisplayName("同一商户内幂等键复用同一支付单，不同商户可各自建单")
    void idempotencyIsScopedToMerchant() {
        String merchantA = createMerchant();
        String merchantB = createMerchant();
        String keyA = createKey(merchantA);
        String keyB = createKey(merchantB);
        String merchantOrderNo = unique("M");
        String idempotencyKey = unique("IDEM");

        String first =
                extractId(createPayment(keyA, merchantOrderNo, idempotencyKey).getBody());
        String repeated =
                extractId(createPayment(keyA, merchantOrderNo, idempotencyKey).getBody());
        String otherMerchant =
                extractId(createPayment(keyB, merchantOrderNo, idempotencyKey).getBody());

        assertEquals(first, repeated);
        assertNotEquals(first, otherMerchant);
        assertEquals(merchantA, merchantOf(first));
        assertEquals(merchantB, merchantOf(otherMerchant));
    }

    @Test
    @DisplayName("商户密钥不能访问对账接口")
    void merchantKeyCannotAccessReconciliation() {
        String key = createKey(createMerchant());

        ResponseEntity<String> response = rest.exchange(
                "/api/reconciliation/batches", HttpMethod.GET, new HttpEntity<>(jsonHeaders(key)), String.class);

        assertEquals(403, response.getStatusCode().value());
        assertTrue(response.getBody().contains("无权访问"));
    }

    @Test
    @DisplayName("存在有效商户密钥时，缺失或无效密钥返回 401")
    void missingOrInvalidKeyRejected() {
        createKey(createMerchant());

        ResponseEntity<String> missing = rest.getForEntity("/api/payments/PO-missing", String.class);
        assertEquals(401, missing.getStatusCode().value());

        ResponseEntity<String> invalid = rest.exchange(
                "/api/payments/PO-missing", HttpMethod.GET, new HttpEntity<>(jsonHeaders("mpk_invalid")), String.class);
        assertEquals(401, invalid.getStatusCode().value());
    }

    @Test
    @DisplayName("吊销后的密钥立即失效")
    void revokedKeyRejected() {
        String merchantId = createMerchant();
        String key = createKey(merchantId);
        String keyId = jdbc.sql("SELECT id FROM merchant_api_key WHERE key_hash = :hash")
                .param("hash", ApiKeyHasher.sha256Hex(key))
                .query(String.class)
                .single();

        assertTrue(apiKeys.revoke(keyId, Instant.now()));

        ResponseEntity<String> response = rest.exchange(
                "/api/payments/PO-missing", HttpMethod.GET, new HttpEntity<>(jsonHeaders(key)), String.class);
        assertEquals(401, response.getStatusCode().value());
    }

    @Test
    @DisplayName("停用商户后其 API Key 立即被拒")
    void suspendedMerchantKeyRejected() {
        String merchantId = createMerchant();
        String key = createKey(merchantId);
        assertTrue(adminRepository.updateMerchantStatus(merchantId, "SUSPENDED"));

        ResponseEntity<String> response = rest.exchange(
                "/api/payments/PO-missing", HttpMethod.GET, new HttpEntity<>(jsonHeaders(key)), String.class);

        assertEquals(403, response.getStatusCode().value());
        assertTrue(response.getBody().contains("商户已停用"));
    }

    @Test
    @DisplayName("过期 API Key 被拒")
    void expiredKeyRejected() {
        String merchantId = createMerchant();
        String plaintext = ApiKeyHasher.generate();
        assertTrue(apiKeys.insert(
                "KEY-" + UUID.randomUUID().toString().replace("-", ""),
                merchantId,
                "过期密钥",
                ApiKeyHasher.prefix(plaintext),
                ApiKeyHasher.sha256Hex(plaintext),
                Instant.now().minusSeconds(7200),
                Instant.now().minusSeconds(3600)));

        ResponseEntity<String> response = rest.exchange(
                "/api/payments/PO-missing", HttpMethod.GET, new HttpEntity<>(jsonHeaders(plaintext)), String.class);

        assertEquals(401, response.getStatusCode().value());
        assertTrue(response.getBody().contains("已过期"));
    }

    private String createMerchant() {
        String id = "MRC-" + UUID.randomUUID().toString().replace("-", "");
        assertTrue(adminRepository.insertMerchant(id, "code-" + id.toLowerCase(), "测试商户"));
        return id;
    }

    private String createKey(String merchantId) {
        String plaintext = ApiKeyHasher.generate();
        String id = "KEY-" + UUID.randomUUID().toString().replace("-", "");
        assertTrue(apiKeys.insert(
                id,
                merchantId,
                "测试密钥",
                ApiKeyHasher.prefix(plaintext),
                ApiKeyHasher.sha256Hex(plaintext),
                Instant.now(),
                null));
        return plaintext;
    }

    private ResponseEntity<String> createPayment(String key, String merchantOrderNo, String idempotencyKey) {
        String body = "{\"merchantOrderNo\":\"" + merchantOrderNo
                + "\",\"amountMinor\":1000,\"currency\":\"CNY\",\"subject\":\"测试\",\"idempotencyKey\":\""
                + idempotencyKey + "\"}";
        return rest.postForEntity("/api/payments", new HttpEntity<>(body, jsonHeaders(key)), String.class);
    }

    private String merchantOf(String paymentOrderId) {
        return jdbc.sql("SELECT merchant_id FROM payment_order WHERE id = :id")
                .param("id", paymentOrderId)
                .query(String.class)
                .single();
    }

    private static String extractId(String body) {
        return body.replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
    }

    private static String refundBody() {
        return "{\"amountMinor\":500,\"currency\":\"CNY\",\"idempotencyKey\":\"" + unique("RIDEM")
                + "\",\"reason\":\"测试退款\"}";
    }

    private static HttpHeaders jsonHeaders(String apiKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(ApiKeyFilter.HEADER_NAME, apiKey);
        return headers;
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}
