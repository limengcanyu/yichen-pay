package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
import io.github.rock.yichen.pay.app.console.MerchantApiKeyRepository;
import io.github.rock.yichen.pay.app.security.ApiKeyFilter;
import io.github.rock.yichen.pay.app.security.ApiKeyHasher;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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
 * 订阅子树的商户隔离（ADR 0038）：商户密钥只能访问本商户的订阅、账单与支付方式，
 * 平台全局密钥不受限（不因默认商户而收敛）。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.security.api-key=platform-test-key",
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000"
        })
@Testcontainers
class SubscriptionMerchantScopeIntegrationTest {

    private static final String PLATFORM_KEY = "platform-test-key";
    private static final String CUSTOMER = "C-SHARED";
    private static final String MERCHANT_A = "MRC-SCOPE-A";
    private static final String MERCHANT_B = "MRC-SCOPE-B";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant PERIOD_START = NOW.minus(10, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = NOW.plus(20, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = NOW.plus(5, ChronoUnit.DAYS);
    private static final Instant DUE_AT = PERIOD_END;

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

    @Autowired
    private MerchantApiKeyRepository apiKeys;

    @Autowired
    private JdbcClient jdbc;

    private final String keyA = ApiKeyHasher.generate();
    private final String keyB = ApiKeyHasher.generate();

    @BeforeEach
    void seed() {
        seedMerchant(MERCHANT_A, "scope-a");
        seedMerchant(MERCHANT_B, "scope-b");
        issueKey(MERCHANT_A, keyA);
        issueKey(MERCHANT_B, keyB);
    }

    @Test
    @DisplayName("平台全局密钥不受商户限制，可查任意商户的订阅与账单")
    void platformKeyIsNotLimited() {
        String subscriptionId = newSubscription(MERCHANT_A);
        String invoiceId = subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(DUE_AT));

        assertEquals(
                200,
                get("/api/subscriptions/" + subscriptionId, PLATFORM_KEY)
                        .getStatusCode()
                        .value());
        assertEquals(
                200,
                get("/api/invoices/" + invoiceId, PLATFORM_KEY).getStatusCode().value());
    }

    @Test
    @DisplayName("商户密钥只能读本商户订阅，跨商户按不存在处理")
    void merchantKeyReadsOwnSubscriptionOnly() {
        String ownId = newSubscription(MERCHANT_A);
        String otherId = newSubscription(MERCHANT_B);

        ResponseEntity<String> own = get("/api/subscriptions/" + ownId, keyA);
        assertEquals(200, own.getStatusCode().value());
        assertTrue(own.getBody().contains(ownId));

        ResponseEntity<String> other = get("/api/subscriptions/" + otherId, keyA);
        assertEquals(404, other.getStatusCode().value());
    }

    @Test
    @DisplayName("按客户列订阅只返回本商户的记录，limit 之前就完成过滤")
    void merchantKeyListsOnlyOwnSubscriptions() {
        // 单测之间共享数据库，这里用独立客户号，避免同客户的历史订阅混进列表
        String customer = CUSTOMER + "-" + UUID.randomUUID();
        String ownId = newSubscription(customer, MERCHANT_A);
        newSubscription(customer, MERCHANT_B);

        ResponseEntity<String> response = get("/api/subscriptions?customerId=" + customer + "&limit=10", keyA);

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains(ownId));
        assertEquals(1, countListEntries(response.getBody()));
    }

    @Test
    @DisplayName("跨商户激活、取消与出账均按不存在处理")
    void merchantKeyCannotMutateOtherMerchantSubscription() {
        String otherId = newSubscription(MERCHANT_B);

        assertEquals(
                404,
                post("/api/subscriptions/" + otherId + "/activate", keyA, null)
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                post("/api/subscriptions/" + otherId + "/cancel", keyA, null)
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                post("/api/subscriptions/" + otherId + "/invoices", keyA, "{}")
                        .getStatusCode()
                        .value());
        assertEquals("TRIALING", subscriptions.querySubscription(otherId).status());
        assertEquals(0, invoiceCount(otherId));
    }

    @Test
    @DisplayName("跨商户读账单与用账单发起收款均按不存在处理")
    void merchantKeyCannotReadOrPayOtherMerchantInvoice() {
        String otherId = newSubscription(MERCHANT_B);
        String otherInvoiceId = subscriptions.issueInvoice(otherId, new IssueInvoiceCommand(DUE_AT));

        assertEquals(
                404,
                get("/api/invoices/" + otherInvoiceId, keyA).getStatusCode().value());
        assertEquals(
                404,
                post("/api/invoices/" + otherInvoiceId + "/payments", keyA, null)
                        .getStatusCode()
                        .value());
        assertEquals(0, paymentCount(otherInvoiceId));
    }

    @Test
    @DisplayName("跨商户查询、绑定与解绑支付方式均按不存在处理")
    void merchantKeyCannotTouchOtherMerchantPaymentMethods() {
        String ownId = newSubscription(MERCHANT_A);
        String otherId = newSubscription(MERCHANT_B);
        String ownMethodId = bind(ownId, keyA);
        String otherMethodId = bind(otherId, keyB);

        assertEquals(
                404,
                get("/api/subscriptions/" + otherId + "/payment-methods", keyA)
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                post("/api/subscriptions/" + otherId + "/payment-methods", keyA, bindBody())
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                delete("/api/payment-methods/" + otherMethodId, keyA)
                        .getStatusCode()
                        .value());

        assertEquals(
                204,
                delete("/api/payment-methods/" + ownMethodId, keyA)
                        .getStatusCode()
                        .value());
        assertEquals(1, activeMethods(otherId));
    }

    private void seedMerchant(String id, String code) {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", id)
                .param("code", code)
                .param("name", "隔离商户 " + code)
                .update();
    }

    private void issueKey(String merchantId, String plaintext) {
        long exists = jdbc.sql("SELECT COUNT(*) FROM merchant_api_key WHERE key_hash = :hash")
                .param("hash", ApiKeyHasher.sha256Hex(plaintext))
                .query(Long.class)
                .single();
        if (exists > 0) {
            return;
        }
        assertTrue(apiKeys.insert(
                "KEY-" + UUID.randomUUID().toString().replace("-", ""),
                merchantId,
                "隔离测试密钥",
                ApiKeyHasher.prefix(plaintext),
                ApiKeyHasher.sha256Hex(plaintext),
                Instant.now(),
                null));
    }

    private String newSubscription(String merchantId) {
        return newSubscription(CUSTOMER, merchantId);
    }

    private String newSubscription(String customerId, String merchantId) {
        return subscriptions.createSubscription(new CreateSubscriptionCommand(
                customerId, "PRO", 19900, "CNY", PERIOD_START, PERIOD_END, TRIAL_END, merchantId));
    }

    private String bind(String subscriptionId, String key) {
        ResponseEntity<String> response =
                post("/api/subscriptions/" + subscriptionId + "/payment-methods", key, bindBody());
        assertEquals(201, response.getStatusCode().value());
        return extractId(response.getBody());
    }

    private long invoiceCount(String subscriptionId) {
        return jdbc.sql("SELECT COUNT(*) FROM invoice WHERE subscription_id = :id")
                .param("id", subscriptionId)
                .query(Long.class)
                .single();
    }

    private long paymentCount(String invoiceId) {
        return jdbc.sql("SELECT COUNT(*) FROM payment_order WHERE invoice_id = :id")
                .param("id", invoiceId)
                .query(Long.class)
                .single();
    }

    private long activeMethods(String subscriptionId) {
        return jdbc.sql(
                        "SELECT COUNT(*) FROM subscription_payment_method WHERE subscription_id = :id AND status = 'ACTIVE'")
                .param("id", subscriptionId)
                .query(Long.class)
                .single();
    }

    /** 响应是数组，按顶层对象的花括号计数统计条目，避免引入 JSON 解析。 */
    private static long countListEntries(String body) {
        int depth = 0;
        long count = 0;
        for (char ch : body.toCharArray()) {
            if (ch == '{') {
                if (depth == 0) {
                    count++;
                }
                depth++;
            } else if (ch == '}') {
                depth--;
            }
        }
        return count;
    }

    private ResponseEntity<String> get(String path, String key) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(jsonHeaders(key)), String.class);
    }

    private ResponseEntity<String> post(String path, String key, String body) {
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, jsonHeaders(key)), String.class);
    }

    private ResponseEntity<String> delete(String path, String key) {
        return rest.exchange(path, HttpMethod.DELETE, new HttpEntity<>(jsonHeaders(key)), String.class);
    }

    private static HttpHeaders jsonHeaders(String key) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(ApiKeyFilter.HEADER_NAME, key);
        return headers;
    }

    private static String bindBody() {
        return "{\"provider\":\"fake\",\"token\":\"tok_visa\",\"brand\":\"visa\",\"last4\":\"4242\"}";
    }

    private static String extractId(String body) {
        return body.replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
    }
}
