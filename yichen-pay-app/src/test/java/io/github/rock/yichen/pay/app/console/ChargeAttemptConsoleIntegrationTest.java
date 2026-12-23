package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.app.PaymentApplicationService.CreatePaymentCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionChargeJob;
import io.github.rock.yichen.pay.core.money.Money;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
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

@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.console.admin.username=admin",
            "yichen.console.admin.password=admin-pass"
        })
class ChargeAttemptConsoleIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant PERIOD_START = BASE.minus(10, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = BASE.plus(5, ChronoUnit.DAYS);
    private static final Instant DUE_AT = BASE.minus(2, ChronoUnit.DAYS);
    private static final String MERCHANT_ID = "MRC-CHARGE";
    private static final String MERCHANT_USER = "chargeUser";
    private static final String PASSWORD = "pass-123";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private SubscriptionApplicationService subscriptions;

    @Autowired
    private SubscriptionChargeJob chargeJob;

    @Autowired
    private PaymentApplicationService payments;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("平台管理员按账单查看扣款尝试，包含失败尝试与失败原因")
    void listsChargeAttemptsOfInvoice() {
        String subscriptionId = newSubscription();
        String invoiceId = issueInvoice(subscriptionId);
        bindPaymentMethod(subscriptionId, "fail_card");
        chargeJob.runAt(BASE);

        String paymentOrderId = latestAttemptId(invoiceId);
        Session admin = login("admin", "admin-pass");

        Map<String, Object> page =
                getJson("/api/console/billing/charge-attempts?invoiceId=" + invoiceId, admin.cookieHeader());

        assertEquals(1, ((Number) page.get("total")).intValue());
        List<Map<String, Object>> items = items(page);
        assertEquals(1, items.size());
        Map<String, Object> row = items.get(0);
        assertEquals(paymentOrderId, row.get("paymentOrderId"));
        assertEquals(invoiceId, row.get("invoiceId"));
        assertEquals(subscriptionId, row.get("subscriptionId"));
        assertEquals(1, ((Number) row.get("attemptNo")).intValue());
        assertEquals("FAILED", row.get("status"));
        assertEquals("fake", row.get("provider"));
        assertNotNull(row.get("failureReason"));

        Map<String, Object> succeeded = getJson(
                "/api/console/billing/charge-attempts?invoiceId=" + invoiceId + "&status=SUCCEEDED",
                admin.cookieHeader());
        assertEquals(0, ((Number) succeeded.get("total")).intValue());
    }

    @Test
    @DisplayName("改绑有效支付方式后手动重扣成功，账单转已支付、订阅转正并记录审计")
    void retrySucceedsAfterRebindingPaymentMethod() {
        String subscriptionId = newSubscription();
        String invoiceId = issueInvoice(subscriptionId);
        bindPaymentMethod(subscriptionId, "fail_card");
        chargeJob.runAt(BASE);
        String failedOrderId = latestAttemptId(invoiceId);
        assertEquals("OPEN", subscriptions.queryInvoice(invoiceId).status());

        bindPaymentMethod(subscriptionId, "tok_visa");
        Session admin = login("admin", "admin-pass");

        ResponseEntity<String> response =
                postRetry("/api/console/billing/charge-attempts/" + failedOrderId + "/retry", admin);

        assertEquals(200, response.getStatusCode().value());
        String newOrderNo = jsonField(response.getBody(), "paymentOrderId");
        assertNotNull(newOrderNo);
        assertEquals("SUCCEEDED", jsonField(response.getBody(), "status"));
        // 手动重扣用 M 序号幂等键，与自动阶梯的 A 序号区分
        assertEquals("PAY-" + invoiceId + "-M2", idempotencyKey(newOrderNo));
        assertEquals("PAY-" + invoiceId + "-A1", idempotencyKey(failedOrderId));
        assertEquals("PAID", subscriptions.queryInvoice(invoiceId).status());
        assertEquals("ACTIVE", subscriptions.querySubscription(subscriptionId).status());
        assertEquals("SUCCEEDED", payments.queryPayment(newOrderNo).status());

        Map<String, Object> page =
                getJson("/api/console/billing/charge-attempts?invoiceId=" + invoiceId, admin.cookieHeader());
        assertEquals(2, ((Number) page.get("total")).intValue());

        Integer audits = jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'CHARGE_RETRY' AND target_id = :id")
                .param("id", failedOrderId)
                .query(Integer.class)
                .single();
        assertEquals(1, audits);
    }

    @Test
    @DisplayName("对已成功的支付单重扣返回 409，支付单不存在返回 404")
    void rejectsRetryOnSucceededOrder() {
        String subscriptionId = newSubscription();
        String invoiceId = issueInvoice(subscriptionId);
        bindPaymentMethod(subscriptionId, "tok_visa");
        chargeJob.runAt(BASE);
        String paidOrderId = subscriptions.queryInvoice(invoiceId).paymentOrderId();
        assertNotNull(paidOrderId);
        assertEquals("SUCCEEDED", payments.queryPayment(paidOrderId).status());

        Session admin = login("admin", "admin-pass");

        ResponseEntity<String> conflict =
                postRetry("/api/console/billing/charge-attempts/" + paidOrderId + "/retry", admin);
        assertEquals(409, conflict.getStatusCode().value());

        ResponseEntity<String> missing = postRetry("/api/console/billing/charge-attempts/PO-NOT-EXISTS/retry", admin);
        assertEquals(404, missing.getStatusCode().value());
    }

    @Test
    @DisplayName("商户账号只读本商户的扣款尝试，重扣仍被拒绝")
    void merchantUserSeesOwnAttemptsReadOnly() {
        seedMerchantUser();
        String ownSubscriptionId = newSubscription(MERCHANT_ID);
        String ownInvoiceId = issueInvoice(ownSubscriptionId);
        bindPaymentMethod(ownSubscriptionId, "fail_card");

        String otherSubscriptionId = newSubscription();
        String otherInvoiceId = issueInvoice(otherSubscriptionId);
        bindPaymentMethod(otherSubscriptionId, "fail_card");
        chargeJob.runAt(BASE);
        String failedOrderId = latestAttemptId(ownInvoiceId);

        Session merchant = login(MERCHANT_USER, PASSWORD);
        assertEquals(200, merchant.status());

        Map<String, Object> page = getJson("/api/console/billing/charge-attempts", merchant.cookieHeader());
        assertEquals(1, ((Number) page.get("total")).intValue());
        assertEquals(ownInvoiceId, items(page).get(0).get("invoiceId"));

        // 管理员按账单能查到另一个商户的尝试，商户用户查同一条账单返回空
        Session admin = login("admin", "admin-pass");
        Map<String, Object> visibleToAdmin =
                getJson("/api/console/billing/charge-attempts?invoiceId=" + otherInvoiceId, admin.cookieHeader());
        assertEquals(1, ((Number) visibleToAdmin.get("total")).intValue());
        Map<String, Object> hiddenFromMerchant =
                getJson("/api/console/billing/charge-attempts?invoiceId=" + otherInvoiceId, merchant.cookieHeader());
        assertEquals(0, ((Number) hiddenFromMerchant.get("total")).intValue());

        ResponseEntity<String> retry =
                postRetry("/api/console/billing/charge-attempts/" + failedOrderId + "/retry", merchant);
        assertEquals(403, retry.getStatusCode().value());
        assertFalse(merchant.cookieHeader().isBlank());
    }

    @Test
    @DisplayName("商户可对自己结果未知的扣款单手动回查，渠道确认成功后账单转已支付并留审计")
    void merchantRecoversUnknownCharge() {
        String merchantId = "MRC-RECOVER-" + UUID.randomUUID();
        String username = "recoverUser" + merchantId.substring(12, 18);
        seedMerchantUser(merchantId, username);

        String subscriptionId = newSubscription(merchantId);
        String invoiceId = issueInvoice(subscriptionId);
        bindPaymentMethod(subscriptionId, "unknown_card");
        chargeJob.runAt(BASE);

        String orderId = latestAttemptId(invoiceId);
        assertEquals("PAYING", payments.queryPayment(orderId).status(), "unknown_ 前缀会把单留在支付中");
        assertEquals("OPEN", subscriptions.queryInvoice(invoiceId).status());

        Session merchant = login(username, PASSWORD);
        ResponseEntity<String> response =
                postRetry("/api/console/billing/charge-attempts/" + orderId + "/recover", merchant);

        assertEquals(200, response.getStatusCode().value());
        assertEquals("SUCCEEDED", jsonField(response.getBody(), "outcome"));
        assertEquals("SUCCEEDED", jsonField(response.getBody(), "status"));
        assertEquals("SUCCEEDED", payments.queryPayment(orderId).status());
        assertEquals("PAID", subscriptions.queryInvoice(invoiceId).status(), "回查成功必须回写账单");
        assertEquals(1, audits("CHARGE_RECOVER", orderId), "回查必须留痕");
    }

    @Test
    @DisplayName("渠道侧查无记录时回查不改状态，扣款单与账单都保持原样")
    void keepsUnknownWhenChannelHasNoRecord() {
        String merchantId = "MRC-RECOVER-" + UUID.randomUUID();
        seedMerchant(merchantId);
        String subscriptionId = newSubscription(merchantId);
        String invoiceId = issueInvoice(subscriptionId);
        String orderId = insertUnknownCharge(invoiceId, merchantId);

        Session admin = login("admin", "admin-pass");
        ResponseEntity<String> response =
                postRetry("/api/console/billing/charge-attempts/" + orderId + "/recover", admin);

        assertEquals(200, response.getStatusCode().value());
        assertEquals("STILL_UNKNOWN", jsonField(response.getBody(), "outcome"));
        assertEquals("PAYING", jsonField(response.getBody(), "status"));
        assertEquals("PAYING", payments.queryPayment(orderId).status());
        assertEquals("OPEN", subscriptions.queryInvoice(invoiceId).status());
    }

    @Test
    @DisplayName("普通支付单打到扣款回查端点按不存在返回 404，且不改这张单")
    void rejectsPlainPaymentOrder() {
        String merchantId = "MRC-RECOVER-" + UUID.randomUUID();
        seedMerchant(merchantId);
        String orderNo = payments.createPayment(
                new CreatePaymentCommand(
                        merchantId,
                        "MO-" + UUID.randomUUID(),
                        Money.ofMinor(19900, Currency.getInstance("CNY")),
                        "普通支付单",
                        "IDEM-" + UUID.randomUUID()),
                null);
        assertEquals("PAYING", payments.queryPayment(orderNo).status());

        Session admin = login("admin", "admin-pass");
        ResponseEntity<String> response =
                postRetry("/api/console/billing/charge-attempts/" + orderNo + "/recover", admin);

        assertEquals(404, response.getStatusCode().value(), "扣款尝试集合不含普通支付单");
        assertEquals("PAYING", payments.queryPayment(orderNo).status());
        assertEquals(0, audits("CHARGE_RECOVER", orderNo), "被拒的请求不该留下审计");
    }

    @Test
    @DisplayName("商户账号回查别的商户的扣款单按不存在处理，404 且不动那笔单")
    void rejectsOtherMerchantCharge() {
        String otherMerchantId = "MRC-RECOVER-OTHER-" + UUID.randomUUID();
        seedMerchant(otherMerchantId);
        String subscriptionId = newSubscription(otherMerchantId);
        String invoiceId = issueInvoice(subscriptionId);
        String orderId = insertUnknownCharge(invoiceId, otherMerchantId);

        String merchantId = "MRC-RECOVER-" + UUID.randomUUID();
        String username = "recoverUser" + merchantId.substring(12, 18);
        seedMerchantUser(merchantId, username);
        Session merchant = login(username, PASSWORD);

        ResponseEntity<String> response =
                postRetry("/api/console/billing/charge-attempts/" + orderId + "/recover", merchant);

        assertEquals(404, response.getStatusCode().value());
        assertEquals("PAYING", payments.queryPayment(orderId).status());
        assertEquals(0, audits("CHARGE_RECOVER", orderId), "越权请求不应留下审计");
    }

    @Test
    @DisplayName("未登录调用扣款回查返回 401")
    void rejectsAnonymousRecover() {
        // 先取 CSRF，否则会被 CSRF 过滤器拦成 403
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);

        HttpHeaders headers = headers(cookieHeader(cookies));
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", jsonField(csrf.getBody(), "token"));

        ResponseEntity<String> response = rest.exchange(
                "/api/console/billing/charge-attempts/PO-ANY/recover",
                HttpMethod.POST,
                new HttpEntity<>("{}", headers),
                String.class);

        assertEquals(401, response.getStatusCode().value());
    }

    @Test
    @DisplayName("平台管理员按客户查看订阅与账单列表，账单商户与客户沿订阅继承")
    void adminListsSubscriptionsAndInvoices() {
        String customerId = "C-LIST-" + UUID.randomUUID();
        String subscriptionId = subscriptions.createSubscription(new CreateSubscriptionCommand(
                customerId, "PRO", 19900, "CNY", PERIOD_START, PERIOD_END, TRIAL_END, "MRC-DEFAULT"));
        String invoiceId = issueInvoice(subscriptionId);

        Session admin = login("admin", "admin-pass");

        Map<String, Object> subscriptionsPage =
                getJson("/api/console/billing/subscriptions?customerId=" + customerId, admin.cookieHeader());
        assertEquals(1, ((Number) subscriptionsPage.get("total")).intValue());
        Map<String, Object> subscription = items(subscriptionsPage).get(0);
        assertEquals(subscriptionId, subscription.get("id"));
        assertEquals("MRC-DEFAULT", subscription.get("merchantId"));
        assertEquals(customerId, subscription.get("customerId"));
        assertEquals("PRO", subscription.get("planCode"));
        assertEquals(19900, ((Number) subscription.get("amountMinor")).intValue());
        assertEquals("TRIALING", subscription.get("status"));
        assertFalse((Boolean) subscription.get("cancelAtPeriodEnd"));

        Map<String, Object> invoicesPage =
                getJson("/api/console/billing/invoices?subscriptionId=" + subscriptionId, admin.cookieHeader());
        assertEquals(1, ((Number) invoicesPage.get("total")).intValue());
        Map<String, Object> invoice = items(invoicesPage).get(0);
        assertEquals(invoiceId, invoice.get("id"));
        assertEquals(subscriptionId, invoice.get("subscriptionId"));
        assertEquals(customerId, invoice.get("customerId"));
        assertEquals("MRC-DEFAULT", invoice.get("merchantId"));
        assertEquals("OPEN", invoice.get("status"));
        assertEquals(19900, ((Number) invoice.get("amountMinor")).intValue());
        assertEquals(null, invoice.get("paidAt"));
    }

    @Test
    @DisplayName("商户账号只看到本商户的订阅与账单，管理员可按商户收窄")
    void merchantUserSeesOnlyOwnBillingLists() {
        // 用独立商户与独立用户，避免与同类其它用例共用 MRC-CHARGE 造成计数互相污染
        String merchantId = "MRC-LIST-" + UUID.randomUUID();
        String username = "listUser" + merchantId.substring(9, 17);
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        """)
                .param("id", merchantId)
                .param("code", "list")
                .param("name", "列表商户")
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

        String ownSubscriptionId = newSubscription(merchantId);
        String ownInvoiceId = issueInvoice(ownSubscriptionId);
        String otherSubscriptionId = newSubscription();
        issueInvoice(otherSubscriptionId);

        Session merchant = login(username, PASSWORD);
        assertEquals(200, merchant.status());

        Map<String, Object> ownSubscriptions = getJson("/api/console/billing/subscriptions", merchant.cookieHeader());
        assertEquals(1, ((Number) ownSubscriptions.get("total")).intValue());
        assertEquals(ownSubscriptionId, items(ownSubscriptions).get(0).get("id"));
        assertEquals(merchantId, items(ownSubscriptions).get(0).get("merchantId"));

        Map<String, Object> otherMerchantInvoices =
                getJson("/api/console/billing/invoices?subscriptionId=" + otherSubscriptionId, merchant.cookieHeader());
        assertEquals(0, ((Number) otherMerchantInvoices.get("total")).intValue());

        Map<String, Object> ownInvoices = getJson("/api/console/billing/invoices", merchant.cookieHeader());
        assertEquals(1, ((Number) ownInvoices.get("total")).intValue());
        assertEquals(ownInvoiceId, items(ownInvoices).get(0).get("id"));

        // 管理员带 merchantId 只看该商户；不带参数时该商户的订阅一定在内
        Session admin = login("admin", "admin-pass");
        Map<String, Object> scoped =
                getJson("/api/console/billing/subscriptions?merchantId=" + merchantId, admin.cookieHeader());
        assertEquals(1, ((Number) scoped.get("total")).intValue());
        assertEquals(ownSubscriptionId, items(scoped).get(0).get("id"));
        Map<String, Object> all = getJson("/api/console/billing/subscriptions", admin.cookieHeader());
        assertTrue(((Number) all.get("total")).intValue() >= 2);
    }

    private String newSubscription() {
        return newSubscription(null);
    }

    private String newSubscription(String merchantId) {
        return subscriptions.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(), "PRO", 19900, "CNY", PERIOD_START, PERIOD_END, TRIAL_END, merchantId));
    }

    private String issueInvoice(String subscriptionId) {
        return subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(DUE_AT));
    }

    private void bindPaymentMethod(String subscriptionId, String token) {
        Map<String, Object> body = Map.of("provider", "fake", "token", token, "brand", "visa", "last4", "4242");
        ResponseEntity<Map> response =
                rest.postForEntity("/api/subscriptions/" + subscriptionId + "/payment-methods", body, Map.class);
        assertEquals(201, response.getStatusCode().value());
    }

    /** 失败的扣款单不是「在途」单，直接按账单取最近一条尝试。 */
    private String latestAttemptId(String invoiceId) {
        return jdbc.sql("SELECT id FROM payment_order WHERE invoice_id = :invoiceId ORDER BY created_at DESC LIMIT 1")
                .param("invoiceId", invoiceId)
                .query(String.class)
                .single();
    }

    private String idempotencyKey(String paymentOrderId) {
        return jdbc.sql("SELECT idempotency_key FROM payment_order WHERE id = :id")
                .param("id", paymentOrderId)
                .query(String.class)
                .single();
    }

    /** 直插一张结果未知的扣款单：假渠道侧没有记录，回查必然仍未知。 */
    private String insertUnknownCharge(String invoiceId, String merchantId) {
        String orderId = "PO-UNKNOWN-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,"
                        + " amount_minor, currency, status, provider, channel_trade_no,"
                        + " refunded_minor, failure_reason, created_at, updated_at, invoice_id, payment_method_id)"
                        + " VALUES (:id, :merchantId, :orderNo, :idem, 19900, 'CNY', 'PAYING', 'fake', NULL,"
                        + " 0, NULL, now(), now(), :invoiceId, NULL)")
                .param("id", orderId)
                .param("merchantId", merchantId)
                .param("orderNo", orderId)
                .param("idem", "IDEM-" + UUID.randomUUID())
                .param("invoiceId", invoiceId)
                .update();
        return orderId;
    }

    private int audits(String action, String targetId) {
        return jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = :action AND target_id = :id")
                .param("action", action)
                .param("id", targetId)
                .query(Integer.class)
                .single();
    }

    private void seedMerchant(String merchantId) {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", merchantId)
                .param("code", merchantId.substring(4).toLowerCase().replace('-', 'x'))
                .param("name", "回查商户")
                .update();
    }

    private void seedMerchantUser(String merchantId, String username) {
        seedMerchant(merchantId);
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-" + merchantId)
                .param("merchantId", merchantId)
                .param("username", username)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    private void seedMerchantUser() {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", MERCHANT_ID)
                .param("code", "charge")
                .param("name", "扣款商户")
                .update();
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-CHARGE")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(Map<String, Object> page) {
        return (List<Map<String, Object>>) page.get("items");
    }

    private Map<String, Object> getJson(String path, String cookie) {
        ResponseEntity<Map> response =
                rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value());
        return response.getBody();
    }

    private ResponseEntity<String> get(String path, String cookie) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), String.class);
    }

    private ResponseEntity<String> postRetry(String path, Session session) {
        HttpHeaders headers = headers(session.cookieHeader());
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>("{}", headers), String.class);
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

    private record Session(int status, String body, String cookieHeader, String csrfToken) {}
}
