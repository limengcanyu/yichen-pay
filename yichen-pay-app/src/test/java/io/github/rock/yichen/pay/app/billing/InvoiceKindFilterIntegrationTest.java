package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreatePlanCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreateSubscriptionFromPlanCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.ChangePlanCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
import io.github.rock.yichen.pay.core.billing.BillingPeriod;
import io.github.rock.yichen.pay.core.billing.InvoiceKind;
import java.time.Clock;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 账单按类型过滤（ADR 0055）：开放 API 与控制台都支持 {@code kind}，非法值 400。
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
class InvoiceKindFilterIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant START = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant MID = START.plusSeconds(15 * 24 * 3600);
    private static final BillingPeriod MONTH_30_DAYS = BillingPeriod.days(30);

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
    private SubscriptionApplicationService service;

    @Autowired
    private PlanApplicationService plans;

    @Autowired
    private TestRestTemplate rest;

    @Test
    @DisplayName("按类型过滤只返回对应账单，不传类型返回全部")
    void filtersByKind() {
        String subscriptionId = subscriptionWithProration();

        assertEquals(2, service.listInvoices(subscriptionId, 10).size());

        List<InvoiceDetail> period = service.listInvoices(subscriptionId, InvoiceKind.PERIOD, 10);
        assertEquals(1, period.size());
        assertEquals("PERIOD", period.get(0).kind());

        List<InvoiceDetail> proration = service.listInvoices(subscriptionId, InvoiceKind.PRORATION, 10);
        assertEquals(1, proration.size());
        assertEquals("PRORATION", proration.get(0).kind());
        assertEquals(5_000, proration.get(0).amountMinor());
    }

    @Test
    @DisplayName("开放 API 支持 kind 过滤，非法类型 400")
    void restFiltersByKind() {
        String subscriptionId = subscriptionWithProration();

        ResponseEntity<String> filtered =
                rest.getForEntity("/api/subscriptions/" + subscriptionId + "/invoices?kind=PRORATION", String.class);
        assertEquals(200, filtered.getStatusCode().value());
        assertTrue(filtered.getBody().contains("\"kind\":\"PRORATION\""));
        assertTrue(!filtered.getBody().contains("\"kind\":\"PERIOD\""));

        ResponseEntity<String> all =
                rest.getForEntity("/api/subscriptions/" + subscriptionId + "/invoices", String.class);
        assertEquals(200, all.getStatusCode().value());
        assertTrue(all.getBody().contains("\"kind\":\"PERIOD\""));

        ResponseEntity<String> invalid =
                rest.getForEntity("/api/subscriptions/" + subscriptionId + "/invoices?kind=BOGUS", String.class);
        assertEquals(400, invalid.getStatusCode().value());
    }

    @Test
    @DisplayName("控制台账单列表支持 kind 过滤，非法类型 400")
    void consoleFiltersByKind() {
        String subscriptionId = subscriptionWithProration();

        Session admin = login("admin", "admin-pass");
        ResponseEntity<String> proration = get("/api/console/billing/invoices?size=100&kind=PRORATION", admin);
        assertEquals(200, proration.getStatusCode().value());
        assertTrue(proration.getBody().contains("\"kind\":\"PRORATION\""));
        assertTrue(!proration.getBody().contains("\"kind\":\"PERIOD\""));

        ResponseEntity<String> invalid = get("/api/console/billing/invoices?kind=BOGUS", admin);
        assertEquals(400, invalid.getStatusCode().value());
    }

    /** 出正账单后再升级，凑出「正账单 + 补差账单」两张（升级无需先支付）。 */
    private String subscriptionWithProration() {
        String pro = plans.createPlan(
                new CreatePlanCommand(unique("PRO"), "PRO", 9_900, "CNY", MONTH_30_DAYS, 14), "MRC-DEFAULT");
        String team = plans.createPlan(
                new CreatePlanCommand(unique("TEAM"), "TEAM", 19_900, "CNY", MONTH_30_DAYS, 14), "MRC-DEFAULT");
        String proCode = plans.queryPlan(pro, null).code();
        String subscriptionId = plans.createSubscriptionFromPlan(
                new CreateSubscriptionFromPlanCommand(unique("C"), proCode, START), "MRC-DEFAULT", "MRC-DEFAULT");
        service.activateSubscription(subscriptionId);
        service.issueInvoice(subscriptionId, new IssueInvoiceCommand(MID), null);
        service.changePlan(subscriptionId, new ChangePlanCommand(team));
        return subscriptionId;
    }

    private ResponseEntity<String> get(String path, Session session) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(null, headers), String.class);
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
