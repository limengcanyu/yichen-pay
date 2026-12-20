package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreatePlanCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreateSubscriptionFromPlanCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.ChangePlanCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.SubscriptionDetail;
import io.github.rock.yichen.pay.core.billing.BillingPeriod;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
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
 * 撤销待生效的换套餐登记（ADR 0053）：清空 pending、不改金额与账期、无登记 409、越权 404、控制台留痕。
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
class CancelPlanChangeIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final BillingPeriod MONTH = BillingPeriod.months(1);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private SubscriptionApplicationService service;

    @Autowired
    private PlanApplicationService plans;

    @Autowired
    private SubscriptionBillingJob billingJob;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("撤销降级登记后保持原套餐，期末仍按原金额出账")
    void cancelsPendingAndKeepsOriginalPlan() {
        String pro = newPlan("PRO", 9_900);
        String team = newPlan("TEAM", 19_900);
        String teamCode = plans.queryPlan(team, null).code();
        String subscriptionId = subscribe(team);
        service.activateSubscription(subscriptionId);
        SubscriptionDetail before = service.querySubscription(subscriptionId);

        String proCode = plans.queryPlan(pro, null).code();
        SubscriptionDetail scheduled = service.changePlan(subscriptionId, new ChangePlanCommand(pro));
        assertEquals(proCode, scheduled.pendingPlanCode());

        SubscriptionDetail cancelled = service.cancelPendingPlanChange(subscriptionId);

        assertNull(cancelled.pendingPlanCode());
        assertEquals(teamCode, cancelled.planCode());
        assertEquals(19_900, cancelled.amountMinor());
        assertEquals(before.periodEnd(), cancelled.periodEnd());
        assertTrue(service.listInvoices(subscriptionId, 10).isEmpty());

        billingJob.runAt(before.periodEnd());

        SubscriptionDetail after = service.querySubscription(subscriptionId);
        assertEquals(teamCode, after.planCode());
        assertEquals(19_900, after.amountMinor());
        InvoiceDetail invoice = service.listInvoices(subscriptionId, 10).get(0);
        assertEquals(19_900, invoice.amountMinor());
        assertEquals("PERIOD", invoice.kind());
    }

    @Test
    @DisplayName("没有待生效登记时撤销返回 409，跨商户按订阅不存在 404")
    void rejectsNothingPendingAndCrossMerchant() {
        String pro = newPlan("PRO", 9_900);
        String team = newPlan("TEAM", 19_900);
        String subscriptionId = subscribe(pro);
        service.activateSubscription(subscriptionId);

        assertThrows(PlanChangeRejectedException.class, () -> service.cancelPendingPlanChange(subscriptionId));

        service.changePlan(subscriptionId, new ChangePlanCommand(team));
        assertThrows(NoSuchElementException.class, () -> service.cancelPendingPlanChange(subscriptionId, "MRC-OTHER"));
    }

    @Test
    @DisplayName("控制台撤销写审计，未登录 401")
    void consoleCancelsAndAudits() {
        String pro = newPlan("PRO", 9_900);
        String team = newPlan("TEAM", 19_900);
        String subscriptionId = subscribe(team);
        service.activateSubscription(subscriptionId);
        service.changePlan(subscriptionId, new ChangePlanCommand(pro));

        Session admin = login("admin", "admin-pass");
        ResponseEntity<String> response =
                delete("/api/console/billing/subscriptions/" + subscriptionId + "/plan-change", admin);

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains("\"pendingPlanCode\":null"));

        List<String> audits = jdbc.sql("SELECT detail FROM audit_log WHERE action = 'SUBSCRIPTION_PLAN_CHANGE_CANCEL'"
                        + " AND target_id = :id")
                .param("id", subscriptionId)
                .query(String.class)
                .list();
        assertEquals(1, audits.size());
        assertTrue(audits.get(0).contains("19900"));

        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        Session anonymous = new Session(cookieHeader(cookies), jsonField(csrf.getBody(), "token"));
        assertEquals(
                401,
                delete("/api/console/billing/subscriptions/" + subscriptionId + "/plan-change", anonymous)
                        .getStatusCode()
                        .value());
    }

    private String newPlan(String code, long amountMinor) {
        return plans.createPlan(
                new CreatePlanCommand(unique(code), code, amountMinor, "CNY", MONTH, 14), "MRC-DEFAULT");
    }

    private String subscribe(String planId) {
        String code = plans.queryPlan(planId, null).code();
        return plans.createSubscriptionFromPlan(
                new CreateSubscriptionFromPlanCommand(unique("C"), code, BASE), "MRC-DEFAULT", "MRC-DEFAULT");
    }

    private ResponseEntity<String> delete(String path, Session session) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        return rest.exchange(path, HttpMethod.DELETE, new HttpEntity<>(null, headers), String.class);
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

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    private record Session(String cookieHeader, String csrfToken) {}
}
