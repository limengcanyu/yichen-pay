package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.billing.PlanApplicationService;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreatePlanCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreateSubscriptionFromPlanCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService;
import io.github.rock.yichen.pay.core.billing.BillingPeriod;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
 * 控制台换套餐入口（ADR 0051）：试用期立即生效、写审计、未登录 401。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.console.admin.username=admin",
            "yichen.console.admin.password=admin-pass"
        })
@Testcontainers
class ConsoleSubscriptionPlanChangeIntegrationTest {

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final String MERCHANT = "MRC-PLANCHG";
    private static final BillingPeriod MONTH = BillingPeriod.months(1);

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
    private SubscriptionApplicationService subscriptions;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("控制台换套餐：试用期立即生效、响应带新套餐并写审计")
    void changesPlanAndAudits() {
        String proPlanId = newPlan("PRO", 9_900);
        String teamPlanId = newPlan("TEAM", 19_900);
        String teamCode = plans.queryPlan(teamPlanId, null).code();
        String subscriptionId = subscribe(proPlanId);
        Session admin = login("admin", "admin-pass");

        ResponseEntity<String> response = postJson(
                "/api/console/billing/subscriptions/" + subscriptionId + "/plan",
                admin,
                "{\"planId\":\"" + teamPlanId + "\"}");

        assertEquals(200, response.getStatusCode().value());
        assertEquals(teamCode, jsonField(response.getBody(), "planCode"));
        assertEquals("19900", jsonField(response.getBody(), "amountMinor"));
        assertTrue(response.getBody().contains("\"pendingPlanCode\":null"), "试用期换套餐应立即生效");

        List<String> audits = jdbc.sql(
                        "SELECT detail FROM audit_log WHERE action = 'SUBSCRIPTION_PLAN_CHANGE' AND target_id = :id")
                .param("id", subscriptionId)
                .query(String.class)
                .list();
        assertEquals(1, audits.size());
        assertTrue(audits.get(0).contains(teamCode));
    }

    @Test
    @DisplayName("未登录换套餐返回 401（带 CSRF 凭证时由鉴权拦下，而不是 CSRF 的 403）")
    void rejectsAnonymous() {
        String proPlanId = newPlan("PRO", 9_900);
        String teamPlanId = newPlan("TEAM", 19_900);
        String subscriptionId = subscribe(proPlanId);

        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        Session anonymous = new Session(cookieHeader(cookies), jsonField(csrf.getBody(), "token"));

        assertEquals(
                401,
                postJson(
                                "/api/console/billing/subscriptions/" + subscriptionId + "/plan",
                                anonymous,
                                "{\"planId\":\"" + teamPlanId + "\"}")
                        .getStatusCode()
                        .value());
    }

    private String newPlan(String code, long amountMinor) {
        seedMerchant();
        return plans.createPlan(
                new CreatePlanCommand(code + "-" + UUID.randomUUID(), code, amountMinor, "CNY", MONTH, 14), MERCHANT);
    }

    private String subscribe(String planId) {
        String code = plans.queryPlan(planId, null).code();
        return plans.createSubscriptionFromPlan(
                new CreateSubscriptionFromPlanCommand("C-" + UUID.randomUUID(), code, BASE), MERCHANT, MERCHANT);
    }

    private void seedMerchant() {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO NOTHING
                        """)
                .param("id", MERCHANT)
                .param("code", MERCHANT.toLowerCase())
                .param("name", "换套餐商户")
                .update();
    }

    private ResponseEntity<String> postJson(String path, Session session, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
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
        String needle = "\"" + field + "\":";
        int idx = body.indexOf(needle);
        if (idx < 0) {
            return null;
        }
        int start = idx + needle.length();
        char first = body.charAt(start);
        if (first == '"') {
            int end = body.indexOf('"', start + 1);
            return body.substring(start + 1, end);
        }
        int end = start;
        while (end < body.length() && ",}".indexOf(body.charAt(end)) < 0) {
            end++;
        }
        return body.substring(start, end).trim();
    }

    private record Session(String cookieHeader, String csrfToken) {}
}
