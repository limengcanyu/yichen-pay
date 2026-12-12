package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.console.ConsoleAdminRepository;
import io.github.rock.yichen.pay.app.console.MerchantApiKeyRepository;
import io.github.rock.yichen.pay.app.security.ApiKeyFilter;
import io.github.rock.yichen.pay.app.security.ApiKeyHasher;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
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
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 商户维度配额端到端验证：只有通过商户密钥鉴权的开放接口请求计入配额，
 * 同一商户超限返回 429，其他商户与平台全局密钥互不影响。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.security.api-key=platform-test-key",
            "yichen.rate-limit.enabled=false",
            "yichen.rate-limit.merchant-requests-per-minute=3",
            "yichen.rate-limit.max-clients=100",
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000"
        })
@Testcontainers
class MerchantRateLimitIntegrationTest {

    private static final String PLATFORM_KEY = "platform-test-key";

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
    private MeterRegistry meterRegistry;

    @Test
    @DisplayName("同一商户超出每分钟配额返回 429，其他商户与平台全局密钥不受影响")
    void rejectsOnlyExceedingMerchant() {
        String limitedKey = createKey(createMerchant());
        String otherMerchantKey = createKey(createMerchant());
        Counter counter =
                meterRegistry.find("yichen.merchant_rate_limit.rejected").counter();
        double before = counter == null ? 0 : counter.count();

        for (int i = 0; i < 3; i++) {
            assertEquals(404, get(limitedKey, "PO-" + i));
        }

        ResponseEntity<String> limited = rest.exchange(
                "/api/payments/PO-limited", HttpMethod.GET, new HttpEntity<>(headers(limitedKey)), String.class);
        assertEquals(429, limited.getStatusCode().value());
        assertTrue(limited.getBody().contains("商户请求超出配额"));
        assertEquals("20", limited.getHeaders().getFirst("Retry-After"));
        assertEquals(
                before + 1,
                meterRegistry
                        .find("yichen.merchant_rate_limit.rejected")
                        .counter()
                        .count());

        assertEquals(404, get(otherMerchantKey, "PO-other-merchant"));
        assertEquals(404, get(PLATFORM_KEY, "PO-platform"));
    }

    @Test
    @DisplayName("控制台接口不消耗商户配额")
    void consoleRequestsAreNotLimited() {
        for (int i = 0; i < 5; i++) {
            ResponseEntity<String> response = rest.getForEntity("/api/console/auth/csrf", String.class);
            assertEquals(200, response.getStatusCode().value());
        }
    }

    private int get(String apiKey, String paymentId) {
        return rest.exchange(
                        "/api/payments/" + paymentId, HttpMethod.GET, new HttpEntity<>(headers(apiKey)), String.class)
                .getStatusCode()
                .value();
    }

    private String createMerchant() {
        String id = "MRC-" + UUID.randomUUID().toString().replace("-", "");
        assertTrue(adminRepository.insertMerchant(id, "code-" + id.toLowerCase(), "测试商户"));
        return id;
    }

    private String createKey(String merchantId) {
        String plaintext = ApiKeyHasher.generate();
        assertTrue(apiKeys.insert(
                "KEY-" + UUID.randomUUID().toString().replace("-", ""),
                merchantId,
                "限流测试密钥",
                ApiKeyHasher.prefix(plaintext),
                ApiKeyHasher.sha256Hex(plaintext),
                Instant.now(),
                null));
        return plaintext;
    }

    private static HttpHeaders headers(String apiKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(ApiKeyFilter.HEADER_NAME, apiKey);
        return headers;
    }
}
