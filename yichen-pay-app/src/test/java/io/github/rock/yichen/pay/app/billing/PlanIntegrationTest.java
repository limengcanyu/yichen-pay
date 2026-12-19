package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.console.MerchantApiKeyRepository;
import io.github.rock.yichen.pay.app.security.ApiKeyHasher;
import io.github.rock.yichen.pay.core.billing.Plan;
import io.github.rock.yichen.pay.core.billing.PlanStatus;
import io.github.rock.yichen.pay.core.port.PlanRepository;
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
 * 套餐主数据与按套餐建订阅（ADR 0043）：商户内编码唯一、归档不可用、
 * 账期与金额由套餐推导、商户密钥只看本商户口径。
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
class PlanIntegrationTest {

    private static final String PLATFORM_KEY = "platform-test-key";
    private static final String MERCHANT_A = "MRC-PLAN-A";
    private static final String MERCHANT_B = "MRC-PLAN-B";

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
        seedMerchant(MERCHANT_A, "plan-a");
        seedMerchant(MERCHANT_B, "plan-b");
        issueKey(MERCHANT_A, keyA);
        issueKey(MERCHANT_B, keyB);
    }

    @Test
    @DisplayName("创建套餐落到上下文商户，返回价格、账期与试用天数")
    void createsPlanUnderContextMerchant() {
        String code = "PRO-" + UUID.randomUUID();
        ResponseEntity<String> response = post("/api/plans", keyA, planBody(code, 19900, 30, 14));

        assertEquals(201, response.getStatusCode().value());
        String planId = extractId(response.getBody());
        assertNotNull(planId);

        PlanApplicationService.PlanDetail detail = plans.queryPlan(planId, MERCHANT_A);
        assertEquals(code, detail.code());
        assertEquals(19900, detail.amountMinor());
        assertEquals("CNY", detail.currency());
        assertEquals("DAY", detail.periodUnit());
        assertEquals(30, detail.periodLength());
        assertEquals(14, detail.trialDays());
        assertEquals("ACTIVE", detail.status());
        assertEquals(MERCHANT_A, detail.merchantId());
    }

    @Test
    @DisplayName("同一商户内套餐编码唯一，不同商户可以重名")
    void rejectsDuplicateCodeWithinMerchant() {
        String code = "DUP-" + UUID.randomUUID();

        assertEquals(
                201,
                post("/api/plans", keyA, planBody(code, 9900, 30, 14))
                        .getStatusCode()
                        .value());
        assertEquals(
                409,
                post("/api/plans", keyA, planBody(code, 19900, 30, 14))
                        .getStatusCode()
                        .value());
        assertEquals(
                201,
                post("/api/plans", keyB, planBody(code, 19900, 30, 14))
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("商户密钥只列出本商户套餐，跨商户查询按不存在处理")
    void merchantKeySeesOnlyOwnPlans() {
        String ownPlanId = extractId(post("/api/plans", keyA, planBody("OWN-" + UUID.randomUUID(), 9900, 30, 14))
                .getBody());
        String otherPlanId = extractId(post("/api/plans", keyB, planBody("OTHER-" + UUID.randomUUID(), 9900, 30, 14))
                .getBody());

        ResponseEntity<String> list = get("/api/plans?limit=200", keyA);
        assertEquals(200, list.getStatusCode().value());
        assertTrue(list.getBody().contains(ownPlanId));
        assertFalse(list.getBody().contains(otherPlanId));

        assertEquals(200, get("/api/plans/" + ownPlanId, keyA).getStatusCode().value());
        assertEquals(404, get("/api/plans/" + otherPlanId, keyA).getStatusCode().value());
    }

    @Test
    @DisplayName("按套餐建订阅由套餐推导金额、账期与试用，订阅记录套餐编码")
    void createsSubscriptionFromPlan() {
        String code = "DERIVE-" + UUID.randomUUID();
        String planId =
                extractId(post("/api/plans", keyA, planBody(code, 29900, 30, 7)).getBody());
        assertNotNull(planId);

        Instant startAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        ResponseEntity<String> response = post(
                "/api/subscriptions/from-plan",
                keyA,
                "{\"customerId\":\"C-" + UUID.randomUUID() + "\",\"planCode\":\"" + code + "\",\"startAt\":\"" + startAt
                        + "\"}");

        assertEquals(201, response.getStatusCode().value());
        String subscriptionId = extractId(response.getBody());
        SubscriptionApplicationService.SubscriptionDetail detail = subscriptions.querySubscription(subscriptionId);

        assertEquals(code, detail.planCode());
        assertEquals(29900, detail.amountMinor());
        assertEquals("TRIALING", detail.status());
        assertEquals(startAt, detail.periodStart());
        assertEquals(startAt.plus(30, ChronoUnit.DAYS), detail.periodEnd());
    }

    @Test
    @DisplayName("已归档套餐不能创建新订阅")
    void rejectsArchivedPlanForNewSubscription() {
        String code = "ARCH-" + UUID.randomUUID();
        String planId =
                extractId(post("/api/plans", keyA, planBody(code, 9900, 30, 14)).getBody());

        Plan plan = planRepository.findById(planId).orElseThrow();
        plan.archive(Instant.now());
        planRepository.update(plan);
        assertEquals(
                PlanStatus.ARCHIVED,
                planRepository.findById(planId).orElseThrow().status());

        ResponseEntity<String> response =
                post("/api/subscriptions/from-plan", keyA, "{\"customerId\":\"C-X\",\"planCode\":\"" + code + "\"}");

        assertEquals(409, response.getStatusCode().value());
    }

    @Test
    @DisplayName("试用天数为 0 与金额非正数都返回 400")
    void rejectsInvalidPlanNumbers() {
        assertEquals(
                400,
                post("/api/plans", keyA, planBody("ZERO-" + UUID.randomUUID(), 9900, 30, 0))
                        .getStatusCode()
                        .value());
        assertEquals(
                400,
                post("/api/plans", keyA, planBody("NEG-" + UUID.randomUUID(), 0, 30, 14))
                        .getStatusCode()
                        .value());
    }

    private static String planBody(String code, long amountMinor, int periodDays, int trialDays) {
        return "{\"code\":\"" + code + "\",\"name\":\"套餐 " + code + "\",\"amountMinor\":" + amountMinor
                + ",\"currency\":\"CNY\",\"periodDays\":" + periodDays + ",\"trialDays\":" + trialDays + "}";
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
                .param("name", "套餐商户 " + code)
                .update();
    }

    private void issueKey(String merchantId, String plaintext) {
        assertTrue(apiKeys.insert(
                "KEY-" + UUID.randomUUID().toString().replace("-", ""),
                merchantId,
                "套餐测试密钥",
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
