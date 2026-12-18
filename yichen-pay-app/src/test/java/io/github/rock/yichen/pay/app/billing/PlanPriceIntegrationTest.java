package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.console.MerchantApiKeyRepository;
import io.github.rock.yichen.pay.app.security.ApiKeyHasher;
import io.github.rock.yichen.pay.core.billing.PlanPrice;
import io.github.rock.yichen.pay.core.port.PlanRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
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
 * 套餐价目版本化（ADR 0046）：建套餐即写 v1 在售价、改价退役旧版本并同步投影、
 * 存量订阅金额与价目来源不变、归档后不可改价、商户越权 404。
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
class PlanPriceIntegrationTest {

    private static final String MERCHANT_A = "MRC-PRICE-A";
    private static final String MERCHANT_B = "MRC-PRICE-B";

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
    private PlanApplicationService plans;

    @Autowired
    private PlanRepository planRepository;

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
        seedMerchant(MERCHANT_A, "price-a");
        seedMerchant(MERCHANT_B, "price-b");
        issueKey(MERCHANT_A, keyA);
        issueKey(MERCHANT_B, keyB);
    }

    @Test
    @DisplayName("建套餐即写入 v1 在售价目，套餐详情带价目版本")
    void createsPlanWithInitialActivePrice() {
        String planId = createPlan(keyA, "INIT-" + UUID.randomUUID(), 9900);

        List<PlanApplicationService.PlanPriceDetail> prices = plans.listPrices(planId, 50, MERCHANT_A);
        assertEquals(1, prices.size());
        PlanApplicationService.PlanPriceDetail price = prices.get(0);
        assertEquals(1, price.versionNo());
        assertEquals(9900, price.amountMinor());
        assertEquals("CNY", price.currency());
        assertEquals("ACTIVE", price.status());
        assertNull(price.retiredAt());

        PlanApplicationService.PlanDetail detail = plans.queryPlan(planId, MERCHANT_A);
        assertEquals(price.id(), detail.priceId());
        assertEquals(1, detail.priceVersion());
        assertEquals(9900, detail.amountMinor());
    }

    @Test
    @DisplayName("改价把旧版本置 RETIRED，新版本生效并同步套餐投影")
    void repriceRetiresOldVersionAndUpdatesProjection() {
        String planId = createPlan(keyA, "REP-" + UUID.randomUUID(), 9900);

        ResponseEntity<String> response = postPrice(planId, keyA, 19900, "CNY", null);

        assertEquals(201, response.getStatusCode().value());
        List<PlanApplicationService.PlanPriceDetail> prices = plans.listPrices(planId, 50, MERCHANT_A);
        assertEquals(2, prices.size());
        // 版本号倒序：v2 在售，v1 已退役
        assertEquals(2, prices.get(0).versionNo());
        assertEquals(19900, prices.get(0).amountMinor());
        assertEquals("ACTIVE", prices.get(0).status());
        assertEquals(1, prices.get(1).versionNo());
        assertEquals(9900, prices.get(1).amountMinor());
        assertEquals("RETIRED", prices.get(1).status());
        assertNotNull(prices.get(1).retiredAt());

        PlanApplicationService.PlanDetail detail = plans.queryPlan(planId, MERCHANT_A);
        assertEquals(19900, detail.amountMinor());
        assertEquals(prices.get(0).id(), detail.priceId());
        assertEquals(2, detail.priceVersion());
    }

    @Test
    @DisplayName("改价不影响存量订阅金额，新订阅按新价目计价并记录价目来源")
    void repriceKeepsExistingSubscriptionSnapshot() {
        String code = "SNAP-" + UUID.randomUUID();
        String planId = createPlan(keyA, code, 9900);
        String oldPriceId = plans.queryPlan(planId, MERCHANT_A).priceId();
        String subscriptionId = createSubscriptionFromPlan(keyA, code);

        assertEquals(
                201, postPrice(planId, keyA, 19900, "CNY", null).getStatusCode().value());

        SubscriptionApplicationService.SubscriptionDetail existing = subscriptions.querySubscription(subscriptionId);
        assertEquals(9900, existing.amountMinor());
        assertEquals(oldPriceId, planPriceIdOf(subscriptionId));

        String newPriceId = plans.queryPlan(planId, MERCHANT_A).priceId();
        String newSubscriptionId = createSubscriptionFromPlan(keyA, code);
        assertEquals(19900, subscriptions.querySubscription(newSubscriptionId).amountMinor());
        assertEquals(newPriceId, planPriceIdOf(newSubscriptionId));
    }

    @Test
    @DisplayName("生效时间只作记录，按传入值落库")
    void storesEffectiveFromAsGiven() {
        String planId = createPlan(keyA, "EFF-" + UUID.randomUUID(), 9900);
        Instant effectiveFrom = Instant.now().truncatedTo(ChronoUnit.SECONDS).plus(30, ChronoUnit.DAYS);

        assertEquals(
                201,
                postPrice(planId, keyA, 12900, "CNY", effectiveFrom)
                        .getStatusCode()
                        .value());

        List<PlanApplicationService.PlanPriceDetail> prices = plans.listPrices(planId, 50, MERCHANT_A);
        assertEquals(effectiveFrom, prices.get(0).effectiveFrom());
    }

    @Test
    @DisplayName("新价与在售价相同、币种变更、已归档套餐都拒绝改价")
    void rejectsInvalidReprice() {
        String planId = createPlan(keyA, "BAD-" + UUID.randomUUID(), 9900);

        assertEquals(
                409, postPrice(planId, keyA, 9900, "CNY", null).getStatusCode().value());
        assertEquals(
                409, postPrice(planId, keyA, 19900, "USD", null).getStatusCode().value());

        PlanApplicationService.PlanDetail archived = plans.archivePlan(planId, MERCHANT_A);
        assertEquals("ARCHIVED", archived.status());
        assertEquals(
                409, postPrice(planId, keyA, 19900, "CNY", null).getStatusCode().value());
    }

    @Test
    @DisplayName("金额非正数返回 400，且不产生新版本")
    void rejectsNonPositiveAmount() {
        String planId = createPlan(keyA, "ZERO-" + UUID.randomUUID(), 9900);

        assertEquals(
                400, postPrice(planId, keyA, 0, "CNY", null).getStatusCode().value());
        assertEquals(1, plans.listPrices(planId, 50, MERCHANT_A).size());
    }

    @Test
    @DisplayName("商户密钥改不了别家套餐的价，也看不到别家的价目历史")
    void merchantKeyCannotTouchOtherMerchantPlan() {
        String planId = createPlan(keyA, "OWN-" + UUID.randomUUID(), 9900);

        assertEquals(
                404, postPrice(planId, keyB, 19900, "CNY", null).getStatusCode().value());
        assertEquals(
                404,
                get("/api/plans/" + planId + "/prices", keyB).getStatusCode().value());
        assertEquals(
                200,
                get("/api/plans/" + planId + "/prices", keyA).getStatusCode().value());

        List<PlanPrice> after = planRepository.listPrices(planId, 50);
        assertEquals(1, after.size());
        assertTrue(after.get(0).isActive());
    }

    private String createPlan(String key, String code, long amountMinor) {
        ResponseEntity<String> response = post(
                "/api/plans",
                key,
                "{\"code\":\"" + code + "\",\"name\":\"套餐 " + code + "\",\"amountMinor\":" + amountMinor
                        + ",\"currency\":\"CNY\",\"periodDays\":30,\"trialDays\":14}");
        assertEquals(201, response.getStatusCode().value());
        String planId = extractId(response.getBody());
        assertNotNull(planId);
        return planId;
    }

    private ResponseEntity<String> postPrice(
            String planId, String key, long amountMinor, String currency, Instant effectiveFrom) {
        String body = "{\"amountMinor\":" + amountMinor + ",\"currency\":\"" + currency + "\""
                + (effectiveFrom == null ? "" : ",\"effectiveFrom\":\"" + effectiveFrom + "\"")
                + "}";
        return post("/api/plans/" + planId + "/prices", key, body);
    }

    private String createSubscriptionFromPlan(String key, String planCode) {
        ResponseEntity<String> response = post(
                "/api/subscriptions/from-plan",
                key,
                "{\"customerId\":\"C-" + UUID.randomUUID() + "\",\"planCode\":\"" + planCode + "\"}");
        assertEquals(201, response.getStatusCode().value());
        String id = extractId(response.getBody());
        assertNotNull(id);
        return id;
    }

    private String planPriceIdOf(String subscriptionId) {
        return jdbc.sql("SELECT plan_price_id FROM subscription WHERE id = :id")
                .param("id", subscriptionId)
                .query(String.class)
                .optional()
                .orElse(null);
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
                .param("name", "价目商户 " + code)
                .update();
    }

    private void issueKey(String merchantId, String plaintext) {
        assertTrue(apiKeys.insert(
                "KEY-" + UUID.randomUUID().toString().replace("-", ""),
                merchantId,
                "价目测试密钥",
                ApiKeyHasher.prefix(plaintext),
                ApiKeyHasher.sha256Hex(plaintext),
                Instant.now(),
                null));
    }

    private ResponseEntity<String> get(String path, String key) {
        HttpHeaders headers = new HttpHeaders();
        headers.add("X-API-Key", key);
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    private ResponseEntity<String> post(String path, String key, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-API-Key", key);
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }

    private static String extractId(String body) {
        if (body == null) {
            return null;
        }
        int idx = body.indexOf("\"id\":\"");
        if (idx < 0) {
            return null;
        }
        int start = idx + 6;
        return body.substring(start, body.indexOf('"', start));
    }
}
