package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreatePlanCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreateSubscriptionFromPlanCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.SubscriptionDetail;
import io.github.rock.yichen.pay.core.billing.BillingPeriod;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 订阅暂停与恢复（ADR 0057）：暂停冻结账期、恢复按暂停时长顺延，控制台两个端点写审计。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.console.admin.username=admin",
            "yichen.console.admin.password=admin-pass"
        })
@Testcontainers
@AutoConfigureTestRestTemplate
class SubscriptionPauseIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant START = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant MID = Instant.parse("2026-12-16T00:00:00Z");
    private static final BillingPeriod MONTH_30_DAYS = BillingPeriod.days(30);
    private static final String MERCHANT_A = "MRC-PAUSE-A";
    private static final String MERCHANT_B = "MRC-PAUSE-B";
    private static final String PASSWORD = "pass-123";

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(MID, ZoneOffset.UTC);
        }
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private SubscriptionApplicationService subscriptions;

    @Autowired
    private PlanApplicationService plans;

    @Autowired
    private SubscriptionBillingJob billingJob;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("暂停期间到期也不推进不出账，恢复按暂停时长顺延后再到期才出账")
    void pauseFreezesBillingAndResumeShiftsPeriod() {
        String subscriptionId = subscription(MERCHANT_A, 12_345L);

        subscriptions.pauseSubscription(subscriptionId);
        SubscriptionDetail paused = subscriptions.querySubscription(subscriptionId, null);
        assertEquals("PAUSED", paused.status());
        assertNotNull(pausedAt(subscriptionId));

        // 暂停中即使远超账期结束，计费任务也扫不到它
        SubscriptionBillingJob.BillingRunSummary skipped = billingJob.runAt(MID.plus(Duration.ofDays(60)));
        assertEquals(0, invoiceCount(subscriptionId));
        assertEquals("PAUSED", status(subscriptionId));
        assertEquals(START, periodStart(subscriptionId));
        assertTrue(skipped.advanced() >= 0);

        // 夹具：把暂停起点挪到 10 天前，模拟「暂停了 10 天」，恢复后账期整体顺延 10 天
        jdbc.sql("UPDATE subscription SET paused_at = :pausedAt WHERE id = :id")
                .param("pausedAt", java.sql.Timestamp.from(MID.minus(Duration.ofDays(10))))
                .param("id", subscriptionId)
                .update();
        subscriptions.resumeSubscription(subscriptionId);
        SubscriptionDetail resumed = subscriptions.querySubscription(subscriptionId, null);
        assertEquals("ACTIVE", resumed.status());
        assertNull(pausedAt(subscriptionId));
        assertEquals(START.plus(Duration.ofDays(10)), periodStart(subscriptionId));
        assertEquals(START.plus(Duration.ofDays(40)), periodEnd(subscriptionId));

        // 顺延后的账期还没到期，任务不推进
        billingJob.runAt(MID);
        assertEquals(0, invoiceCount(subscriptionId));

        // 顺延后到期，推进并出账一期
        billingJob.runAt(START.plus(Duration.ofDays(41)));
        assertEquals(1, invoiceCount(subscriptionId));
        assertEquals(START.plus(Duration.ofDays(40)), firstInvoicePeriodStart(subscriptionId));
    }

    @Test
    @DisplayName("控制台暂停与恢复写审计，越权 404、重复动作与暂停中出账 400")
    void consolePauseAndResume() {
        seedMerchant(MERCHANT_A);
        seedMerchant(MERCHANT_B);
        String own = subscription(MERCHANT_A, 54_321L);
        String other = subscription(MERCHANT_B, 65_432L);
        Session merchant = login(seedUser(MERCHANT_A, "pause-user"), PASSWORD);

        ResponseEntity<String> paused = post("/api/console/billing/subscriptions/" + own + "/pause", merchant);
        assertEquals(200, paused.getStatusCode().value());
        assertTrue(paused.getBody().contains("\"status\":\"PAUSED\""), paused.getBody());

        // 已暂停再暂停是非法的
        assertEquals(
                400,
                post("/api/console/billing/subscriptions/" + own + "/pause", merchant)
                        .getStatusCode()
                        .value());

        // 别家订阅按不存在处理
        assertEquals(
                404,
                post("/api/console/billing/subscriptions/" + other + "/pause", merchant)
                        .getStatusCode()
                        .value());

        // 暂停中不出账
        assertEquals(
                400,
                post("/api/console/billing/subscriptions/" + own + "/invoices", merchant)
                        .getStatusCode()
                        .value());

        ResponseEntity<String> resumed = post("/api/console/billing/subscriptions/" + own + "/resume", merchant);
        assertEquals(200, resumed.getStatusCode().value());
        assertTrue(resumed.getBody().contains("\"status\":\"ACTIVE\""), resumed.getBody());

        List<String> actions = jdbc.sql(
                        "SELECT action FROM audit_log WHERE target_id = :id ORDER BY created_at, action")
                .param("id", own)
                .query(String.class)
                .list();
        assertTrue(actions.contains("SUBSCRIPTION_PAUSE"), actions.toString());
        assertTrue(actions.contains("SUBSCRIPTION_RESUME"), actions.toString());
        assertEquals(0, invoiceCount(own));

        // 未登录：先取 CSRF 才能走到鉴权，否则会被 CSRF 拦成 403
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        HttpHeaders anonymous = new HttpHeaders();
        anonymous.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        anonymous.add("X-XSRF-TOKEN", jsonField(csrf.getBody(), "token"));
        assertEquals(
                401,
                rest.exchange(
                                "/api/console/billing/subscriptions/" + own + "/pause",
                                HttpMethod.POST,
                                new HttpEntity<>(anonymous),
                                String.class)
                        .getStatusCode()
                        .value());
    }

    private String subscription(String merchantId, long amountMinor) {
        seedMerchant(merchantId);
        String planId = plans.createPlan(
                new CreatePlanCommand(unique("PAUSE-PLAN"), "PAUSE", amountMinor, "CNY", MONTH_30_DAYS, 14),
                merchantId);
        String planCode = plans.queryPlan(planId, merchantId).code();
        String subscriptionId = plans.createSubscriptionFromPlan(
                new CreateSubscriptionFromPlanCommand(unique("C"), planCode, START), merchantId, merchantId);
        subscriptions.activateSubscription(subscriptionId);
        return subscriptionId;
    }

    private String status(String subscriptionId) {
        return jdbc.sql("SELECT status FROM subscription WHERE id = :id")
                .param("id", subscriptionId)
                .query(String.class)
                .single();
    }

    private Instant pausedAt(String subscriptionId) {
        List<java.sql.Timestamp> values = jdbc.sql("SELECT paused_at FROM subscription WHERE id = :id")
                .param("id", subscriptionId)
                .query((rs, rowNum) -> rs.getTimestamp("paused_at"))
                .list();
        java.sql.Timestamp value = values.isEmpty() ? null : values.getFirst();
        return value == null ? null : value.toInstant();
    }

    private Instant periodStart(String subscriptionId) {
        return jdbc.sql("SELECT current_period_start FROM subscription WHERE id = :id")
                .param("id", subscriptionId)
                .query(java.sql.Timestamp.class)
                .single()
                .toInstant();
    }

    private Instant periodEnd(String subscriptionId) {
        return jdbc.sql("SELECT current_period_end FROM subscription WHERE id = :id")
                .param("id", subscriptionId)
                .query(java.sql.Timestamp.class)
                .single()
                .toInstant();
    }

    private long invoiceCount(String subscriptionId) {
        return jdbc.sql("SELECT COUNT(*) FROM invoice WHERE subscription_id = :id")
                .param("id", subscriptionId)
                .query(Long.class)
                .single();
    }

    private Instant firstInvoicePeriodStart(String subscriptionId) {
        return jdbc.sql("SELECT period_start FROM invoice WHERE subscription_id = :id ORDER BY period_start LIMIT 1")
                .param("id", subscriptionId)
                .query(java.sql.Timestamp.class)
                .single()
                .toInstant();
    }

    private void seedMerchant(String id) {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", id)
                .param("code", id.toLowerCase())
                .param("name", "暂停商户 " + id)
                .update();
    }

    private String seedUser(String merchantId, String username) {
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-" + UUID.randomUUID())
                .param("merchantId", merchantId)
                .param("username", username)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
        return username;
    }

    private ResponseEntity<String> post(String path, Session session) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>("{}", headers), String.class);
    }

    private Session login(String username, String password) {
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        String token = jsonField(csrf.getBody(), "token");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        headers.add("X-XSRF-TOKEN", token);

        ResponseEntity<String> response = rest.postForEntity(
                "/api/console/auth/login",
                new HttpEntity<>("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}", headers),
                String.class);
        collectCookies(response, cookies);
        return new Session(cookieHeader(cookies), cookies.getOrDefault("XSRF-TOKEN", token));
    }

    private static void collectCookies(ResponseEntity<?> response, Map<String, String> cookies) {
        List<String> setCookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        if (setCookies == null) {
            return;
        }
        for (String setCookie : setCookies) {
            String pair = setCookie.split(";", 2)[0];
            int idx = pair.indexOf('=');
            if (idx > 0) {
                cookies.put(pair.substring(0, idx), pair.substring(idx + 1));
            }
        }
    }

    private static String cookieHeader(Map<String, String> cookies) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : cookies.entrySet()) {
            if (!sb.isEmpty()) {
                sb.append("; ");
            }
            sb.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return sb.toString();
    }

    private static String jsonField(String body, String field) {
        if (body == null) {
            return null;
        }
        String needle = "\"" + field + "\":\"";
        int idx = body.indexOf(needle);
        if (idx < 0) {
            return null;
        }
        int start = idx + needle.length();
        return body.substring(start, body.indexOf('"', start));
    }

    private record Session(String cookieHeader, String csrfToken) {}

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}
