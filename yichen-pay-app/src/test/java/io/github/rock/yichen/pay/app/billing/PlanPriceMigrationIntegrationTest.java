package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.billing.PlanPriceMigrationService.MigrateCommand;
import io.github.rock.yichen.pay.app.billing.PlanPriceMigrationService.MigrationResult;
import io.github.rock.yichen.pay.app.console.MerchantApiKeyRepository;
import io.github.rock.yichen.pay.app.security.ApiKeyHasher;
import java.time.Instant;
import java.util.NoSuchElementException;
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
 * 存量订阅迁移到新价目（ADR 0047）：只改金额快照与来源价目、不动账期与 updatedAt、
 * 跳过逾期/取消与人工改过金额的订阅、分批与幂等、前置校验与越权。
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
class PlanPriceMigrationIntegrationTest {

    private static final String MERCHANT_A = "MRC-MIG-A";
    private static final String MERCHANT_B = "MRC-MIG-B";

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
    private PlanPriceMigrationService migrations;

    @Autowired
    private MerchantApiKeyRepository apiKeys;

    @Autowired
    private JdbcClient jdbc;

    private final String keyA = ApiKeyHasher.generate();

    @BeforeEach
    void seed() {
        seedMerchant(MERCHANT_A, "mig-a");
        seedMerchant(MERCHANT_B, "mig-b");
        issueKey(MERCHANT_A, keyA);
    }

    @Test
    @DisplayName("迁移把试用与正常订阅改到新价目，账期与 updatedAt 不变，并落批次与逐条台账")
    void migratesTrialingAndActiveSubscriptions() {
        String code = "MIG-" + UUID.randomUUID();
        String planId = createPlan(code, 9900);
        String oldPriceId = plans.queryPlan(planId, MERCHANT_A).priceId();
        String trialingId = createSubscriptionFromPlan(code);
        String activeId = createSubscriptionFromPlan(code);
        jdbc.sql("UPDATE subscription SET status = 'ACTIVE' WHERE id = :id")
                .param("id", activeId)
                .update();
        Instant periodEndBefore = periodEndOf(activeId);
        Instant updatedAtBefore = updatedAtOf(activeId);

        reprice(planId, 19900);
        String newPriceId = plans.queryPlan(planId, MERCHANT_A).priceId();
        assertNotEquals(oldPriceId, newPriceId);

        MigrationResult result =
                migrations.migrate(planId, new MigrateCommand(oldPriceId, newPriceId, null), MERCHANT_A);

        assertEquals(2, result.migrated());
        assertEquals(0, result.skipped());
        assertEquals(0, result.remaining());
        assertEquals(1, result.fromVersion());
        assertEquals(2, result.toVersion());
        assertNotNull(result.migrationId());

        for (String subscriptionId : new String[] {trialingId, activeId}) {
            assertEquals(19900, amountMinorOf(subscriptionId));
            assertEquals(newPriceId, planPriceIdOf(subscriptionId));
        }
        // 账期与「最近更新时间」都不动：updatedAt 被逾期宽限期当作进入逾期的时间点
        assertEquals(periodEndBefore, periodEndOf(activeId));
        assertEquals(updatedAtBefore, updatedAtOf(activeId));

        long batches = jdbc.sql(
                        "SELECT COUNT(*) FROM plan_price_migration WHERE id = :id AND migrated_count = 2 AND skipped_count = 0")
                .param("id", result.migrationId())
                .query(Long.class)
                .single();
        assertEquals(1, batches);
        long items = jdbc.sql("SELECT COUNT(*) FROM plan_price_migration_item WHERE migration_id = :id")
                .param("id", result.migrationId())
                .query(Long.class)
                .single();
        assertEquals(2, items);
        long previousAmounts = jdbc.sql(
                        "SELECT COUNT(*) FROM plan_price_migration_item WHERE migration_id = :id AND previous_amount_minor = 9900 AND new_amount_minor = 19900")
                .param("id", result.migrationId())
                .query(Long.class)
                .single();
        assertEquals(2, previousAmounts);
    }

    @Test
    @DisplayName("没有来源价目但金额等于旧价的订阅会迁移，金额被人工改过的不动")
    void migratesLegacySubscriptionsByAmount() {
        String code = "LEG-" + UUID.randomUUID();
        String planId = createPlan(code, 9900);
        String oldPriceId = plans.queryPlan(planId, MERCHANT_A).priceId();
        String legacyId = createSubscriptionFromPlan(code);
        String customId = createSubscriptionFromPlan(code);
        // 模拟 M39 之前创建的订阅：没有来源价目
        jdbc.sql("UPDATE subscription SET plan_price_id = NULL WHERE id = :id")
                .param("id", legacyId)
                .update();
        // 模拟人工改过金额：来源为空且金额与旧价不一致
        jdbc.sql("UPDATE subscription SET plan_price_id = NULL, amount_minor = 8800 WHERE id = :id")
                .param("id", customId)
                .update();

        reprice(planId, 19900);
        String newPriceId = plans.queryPlan(planId, MERCHANT_A).priceId();

        MigrationResult result =
                migrations.migrate(planId, new MigrateCommand(oldPriceId, newPriceId, null), MERCHANT_A);

        assertEquals(1, result.migrated());
        assertEquals(0, result.remaining());
        assertEquals(19900, amountMinorOf(legacyId));
        assertEquals(newPriceId, planPriceIdOf(legacyId));
        assertEquals(8800, amountMinorOf(customId));
        assertNull(planPriceIdOf(customId));
    }

    @Test
    @DisplayName("逾期与已取消的订阅不迁移")
    void skipsPastDueAndCanceled() {
        String code = "CLS-" + UUID.randomUUID();
        String planId = createPlan(code, 9900);
        String oldPriceId = plans.queryPlan(planId, MERCHANT_A).priceId();
        String pastDueId = createSubscriptionFromPlan(code);
        String canceledId = createSubscriptionFromPlan(code);
        jdbc.sql("UPDATE subscription SET status = 'PAST_DUE' WHERE id = :id")
                .param("id", pastDueId)
                .update();
        jdbc.sql("UPDATE subscription SET status = 'CANCELED' WHERE id = :id")
                .param("id", canceledId)
                .update();

        reprice(planId, 19900);
        String newPriceId = plans.queryPlan(planId, MERCHANT_A).priceId();

        MigrationResult result =
                migrations.migrate(planId, new MigrateCommand(oldPriceId, newPriceId, null), MERCHANT_A);

        assertEquals(0, result.migrated());
        assertEquals(0, result.remaining());
        assertEquals(9900, amountMinorOf(pastDueId));
        assertEquals(9900, amountMinorOf(canceledId));
    }

    @Test
    @DisplayName("来源仍在售、目标不是在售价、来源与目标相同、已归档套餐都拒绝迁移")
    void rejectsInvalidMigration() {
        String code = "BAD-" + UUID.randomUUID();
        String planId = createPlan(code, 9900);
        String v1 = plans.queryPlan(planId, MERCHANT_A).priceId();
        reprice(planId, 19900);
        String v2 = plans.queryPlan(planId, MERCHANT_A).priceId();
        createSubscriptionFromPlan(code);

        assertThrows(
                PlanPriceMigrationRejectedException.class,
                () -> migrations.migrate(planId, new MigrateCommand(v2, v2, null), MERCHANT_A));
        assertThrows(
                PlanPriceMigrationRejectedException.class,
                () -> migrations.migrate(planId, new MigrateCommand(v1, v1, null), MERCHANT_A));
        assertThrows(
                PlanPriceMigrationRejectedException.class,
                () -> migrations.migrate(planId, new MigrateCommand(v2, v1, null), MERCHANT_A));

        plans.archivePlan(planId, MERCHANT_A);
        assertThrows(
                PlanPriceMigrationRejectedException.class,
                () -> migrations.migrate(planId, new MigrateCommand(v1, v2, null), MERCHANT_A));

        // 订阅是在改价之后建的，挂在 v2 上，v1→v2 的迁移不会命中它
        assertEquals(19900, amountMinorOfSubscriptionOfPlan(code));
        assertThrows(
                NoSuchElementException.class,
                () -> migrations.migrate("PLAN-NONE", new MigrateCommand(v1, v2, null), MERCHANT_A));
        assertThrows(
                NoSuchElementException.class,
                () -> migrations.migrate(planId, new MigrateCommand(v1, v2, null), MERCHANT_B));
    }

    @Test
    @DisplayName("分批执行：单批按 limit 迁移，重复调用直到 remaining 归零")
    void migratesInBatches() {
        String code = "BAT-" + UUID.randomUUID();
        String planId = createPlan(code, 9900);
        String oldPriceId = plans.queryPlan(planId, MERCHANT_A).priceId();
        for (int i = 0; i < 3; i++) {
            createSubscriptionFromPlan(code);
        }
        reprice(planId, 19900);
        String newPriceId = plans.queryPlan(planId, MERCHANT_A).priceId();

        MigrationResult first = migrations.migrate(planId, new MigrateCommand(oldPriceId, newPriceId, 2), MERCHANT_A);
        assertEquals(2, first.migrated());
        assertEquals(1, first.remaining());

        MigrationResult second = migrations.migrate(planId, new MigrateCommand(oldPriceId, newPriceId, 2), MERCHANT_A);
        assertEquals(1, second.migrated());
        assertEquals(0, second.remaining());

        // 再跑一次不会重复迁移
        MigrationResult third = migrations.migrate(planId, new MigrateCommand(oldPriceId, newPriceId, 2), MERCHANT_A);
        assertEquals(0, third.migrated());
        assertEquals(0, third.remaining());
        long notMigrated = jdbc.sql(
                        "SELECT COUNT(*) FROM subscription WHERE plan_code = :code AND merchant_id = :merchantId AND amount_minor <> 19900")
                .param("code", code)
                .param("merchantId", MERCHANT_A)
                .query(Long.class)
                .single();
        assertEquals(0, notMigrated);
    }

    private String createPlan(String code, long amountMinor) {
        ResponseEntity<String> response = post(
                "/api/plans",
                "{\"code\":\"" + code + "\",\"name\":\"套餐 " + code + "\",\"amountMinor\":" + amountMinor
                        + ",\"currency\":\"CNY\",\"periodDays\":30,\"trialDays\":14}");
        assertEquals(201, response.getStatusCode().value());
        String planId = extractId(response.getBody());
        assertNotNull(planId);
        return planId;
    }

    private void reprice(String planId, long amountMinor) {
        ResponseEntity<String> response =
                post("/api/plans/" + planId + "/prices", "{\"amountMinor\":" + amountMinor + ",\"currency\":\"CNY\"}");
        assertEquals(201, response.getStatusCode().value());
    }

    private String createSubscriptionFromPlan(String planCode) {
        ResponseEntity<String> response = post(
                "/api/subscriptions/from-plan",
                "{\"customerId\":\"C-" + UUID.randomUUID() + "\",\"planCode\":\"" + planCode + "\"}");
        assertEquals(201, response.getStatusCode().value());
        String id = extractId(response.getBody());
        assertNotNull(id);
        return id;
    }

    private long amountMinorOf(String subscriptionId) {
        return jdbc.sql("SELECT amount_minor FROM subscription WHERE id = :id")
                .param("id", subscriptionId)
                .query(Long.class)
                .single();
    }

    private long amountMinorOfSubscriptionOfPlan(String planCode) {
        return jdbc.sql("SELECT amount_minor FROM subscription WHERE plan_code = :code AND merchant_id = :merchantId")
                .param("code", planCode)
                .param("merchantId", MERCHANT_A)
                .query(Long.class)
                .single();
    }

    private String planPriceIdOf(String subscriptionId) {
        return jdbc.sql("SELECT plan_price_id FROM subscription WHERE id = :id")
                .param("id", subscriptionId)
                .query(String.class)
                .optional()
                .orElse(null);
    }

    private Instant periodEndOf(String subscriptionId) {
        return jdbc.sql("SELECT current_period_end FROM subscription WHERE id = :id")
                .param("id", subscriptionId)
                .query(java.sql.Timestamp.class)
                .single()
                .toInstant();
    }

    private Instant updatedAtOf(String subscriptionId) {
        return jdbc.sql("SELECT updated_at FROM subscription WHERE id = :id")
                .param("id", subscriptionId)
                .query(java.sql.Timestamp.class)
                .single()
                .toInstant();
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
                .param("name", "迁移商户 " + code)
                .update();
    }

    private void issueKey(String merchantId, String plaintext) {
        assertTrue(apiKeys.insert(
                "KEY-" + UUID.randomUUID().toString().replace("-", ""),
                merchantId,
                "迁移测试密钥",
                ApiKeyHasher.prefix(plaintext),
                ApiKeyHasher.sha256Hex(plaintext),
                Instant.now(),
                null));
    }

    private ResponseEntity<String> post(String path, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-API-Key", keyA);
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
