package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.billing.InvoicePaymentService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.core.billing.Invoice;
import io.github.rock.yichen.pay.core.port.InvoiceRepository;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 控制台账单作废（ADR 0042）：原因必填、在途单拒绝、终态不可再作废、越权 404。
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
class ConsoleInvoiceVoidIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant PERIOD_START = BASE.minus(10, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = BASE.plus(5, ChronoUnit.DAYS);
    private static final String PASSWORD = "pass-123";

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
    private InvoicePaymentService invoicePayments;

    @Autowired
    private InvoiceRepository invoices;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("作废待支付账单写入原因与审计，作废后退出逾期扫描")
    void voidsOpenInvoiceWithReason() {
        String invoiceId = issuedInvoice("MRC-DEFAULT");
        Session admin = login("admin", "admin-pass");
        assertTrue(openIds(PERIOD_END.plus(30, ChronoUnit.DAYS)).contains(invoiceId));

        ResponseEntity<String> response = postVoid(invoiceId, "套餐变更，重新出账", admin);

        assertEquals(200, response.getStatusCode().value());
        assertEquals("VOID", jsonField(response.getBody(), "status"));
        assertEquals("套餐变更，重新出账", jsonField(response.getBody(), "voidReason"));
        assertEquals(1, auditCount("INVOICE_VOID", invoiceId));
        // 作废后不再进入逾期扫描，避免反复把订阅推到 PAST_DUE
        assertFalse(openIds(PERIOD_END.plus(30, ChronoUnit.DAYS)).contains(invoiceId));
    }

    @Test
    @DisplayName("已支付账单不可作废，返回 400 且状态不变")
    void rejectsVoidForPaidInvoice() {
        String invoiceId = issuedInvoice("MRC-DEFAULT");
        Invoice invoice = invoices.findById(invoiceId).orElseThrow();
        invoice.markPaid("PO-VOID-TEST", BASE);
        invoices.update(invoice);
        Session admin = login("admin", "admin-pass");

        ResponseEntity<String> response = postVoid(invoiceId, "误操作", admin);

        assertEquals(400, response.getStatusCode().value());
        assertEquals("PAID", invoices.findById(invoiceId).orElseThrow().status().name());
        assertEquals(0, auditCount("INVOICE_VOID", invoiceId));
    }

    @Test
    @DisplayName("存在在途支付单时拒绝作废，返回 409")
    void rejectsVoidWhenActivePaymentExists() {
        String invoiceId = issuedInvoice("MRC-DEFAULT");
        String paymentOrderId = invoicePayments.createPayment(invoiceId);
        assertNotNull(paymentOrderId);
        Session admin = login("admin", "admin-pass");

        ResponseEntity<String> response = postVoid(invoiceId, "想撤销这张账单", admin);

        assertEquals(409, response.getStatusCode().value());
        assertEquals("OPEN", invoices.findById(invoiceId).orElseThrow().status().name());
        assertEquals(0, auditCount("INVOICE_VOID", invoiceId));
    }

    @Test
    @DisplayName("重复作废与空原因都返回 400")
    void rejectsRepeatedVoidAndBlankReason() {
        String invoiceId = issuedInvoice("MRC-DEFAULT");
        Session admin = login("admin", "admin-pass");

        assertEquals(400, postVoid(invoiceId, "  ", admin).getStatusCode().value());
        assertEquals(200, postVoid(invoiceId, "首次作废", admin).getStatusCode().value());
        assertEquals(400, postVoid(invoiceId, "再次作废", admin).getStatusCode().value());
        // 只记成功那一条
        assertEquals(1, auditCount("INVOICE_VOID", invoiceId));
    }

    @Test
    @DisplayName("商户用户只能作废本商户账单，越权 404 且不写审计")
    void merchantUserVoidsOnlyOwnInvoices() {
        String merchantId = "MRC-VOID-" + UUID.randomUUID();
        String username = "voidUser" + merchantId.substring(9, 17);
        seedMerchantUser(merchantId, username);

        String ownInvoiceId = issuedInvoice(merchantId);
        String otherInvoiceId = issuedInvoice("MRC-DEFAULT");
        Session merchant = login(username, PASSWORD);
        assertEquals(200, merchant.status());

        assertEquals(
                200, postVoid(ownInvoiceId, "本商户账单作废", merchant).getStatusCode().value());
        ResponseEntity<String> forbidden = postVoid(otherInvoiceId, "越权作废", merchant);

        assertEquals(404, forbidden.getStatusCode().value());
        assertEquals(
                "OPEN", invoices.findById(otherInvoiceId).orElseThrow().status().name());
        assertEquals(0, auditCount("INVOICE_VOID", otherInvoiceId));
        assertEquals(1, auditCountForMerchant("INVOICE_VOID", ownInvoiceId, merchantId));
    }

    @Test
    @DisplayName("未登录作废带 CSRF 也返回 401")
    void rejectsAnonymousVoid() {
        String invoiceId = issuedInvoice("MRC-DEFAULT");

        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", jsonField(csrf.getBody(), "token"));
        headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));

        ResponseEntity<String> response = rest.exchange(
                "/api/console/billing/invoices/" + invoiceId + "/void",
                HttpMethod.POST,
                new HttpEntity<>("{\"reason\":\"匿名\"}", headers),
                String.class);

        assertEquals(401, response.getStatusCode().value());
        assertEquals("OPEN", invoices.findById(invoiceId).orElseThrow().status().name());
    }

    private String issuedInvoice(String merchantId) {
        String subscriptionId = subscriptions.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(), "PRO", 19900, "CNY", PERIOD_START, PERIOD_END, TRIAL_END, merchantId));
        return subscriptions.issueInvoice(subscriptionId, new SubscriptionApplicationService.IssueInvoiceCommand(null));
    }

    private List<String> openIds(Instant asOf) {
        return invoices.findOpenDueBefore(asOf, 500).stream().map(Invoice::id).toList();
    }

    private ResponseEntity<String> postVoid(String invoiceId, String reason, Session session) {
        HttpHeaders headers = headers(session.cookieHeader());
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        return rest.exchange(
                "/api/console/billing/invoices/" + invoiceId + "/void",
                HttpMethod.POST,
                new HttpEntity<>("{\"reason\":\"" + reason + "\"}", headers),
                String.class);
    }

    private void seedMerchantUser(String merchantId, String username) {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        """)
                .param("id", merchantId)
                .param("code", "act")
                .param("name", "账单作废商户")
                .update();
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        """)
                .param("id", "USR-" + merchantId)
                .param("merchantId", merchantId)
                .param("username", username)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    private int auditCount(String action, String targetId) {
        return jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = :action AND target_id = :targetId")
                .param("action", action)
                .param("targetId", targetId)
                .query(Integer.class)
                .single();
    }

    private int auditCountForMerchant(String action, String targetId, String merchantId) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM audit_log
                        WHERE action = :action AND target_id = :targetId AND merchant_id = :merchantId
                        """)
                .param("action", action)
                .param("targetId", targetId)
                .param("merchantId", merchantId)
                .query(Integer.class)
                .single();
    }

    private static HttpHeaders headers(String cookie) {
        HttpHeaders headers = new HttpHeaders();
        if (cookie != null && !cookie.isBlank()) {
            headers.add(HttpHeaders.COOKIE, cookie);
        }
        return headers;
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
        return new Session(
                response.getStatusCode().value(),
                response.getBody(),
                cookieHeader(cookies),
                cookies.getOrDefault("XSRF-TOKEN", token));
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

    private static long jsonLongField(String body, String field) {
        String value = jsonField(body, field);
        assertNotNull(value, field + " 缺失");
        return Long.parseLong(value);
    }

    private record Session(int status, String body, String cookieHeader, String csrfToken) {}
}
