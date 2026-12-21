package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.core.money.Money;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 列表的日期区间过滤（ADR 0069）：左闭右开、日界与按日趋势同一时区、与既有条件可组合。
 *
 * <p>最关键的一条是「上海零点后半小时的交易算今天」——若列表与趋势的日界不一致，图上数出来的笔数
 * 点进来会对不上。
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
class ListDateRangeIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String MERCHANT_ID = "MRC-RANGE";
    private static final String OTHER_MERCHANT_ID = "MRC-RANGE-OTHER";
    private static final String MERCHANT_USER = "rangeUser";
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
    private PaymentApplicationService payments;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void seed() {
        jdbc.sql("DELETE FROM refund_order").update();
        jdbc.sql("DELETE FROM payment_order").update();
        seedMerchant(MERCHANT_ID, "range", "区间商户");
        seedMerchant(OTHER_MERCHANT_ID, "range-other", "区间他商户");
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-RANGE")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("支付列表按单日区间收窄，左闭右开，不串到相邻日")
    @SuppressWarnings("unchecked")
    void filtersPaymentsBySingleDay() {
        LocalDate today = LocalDate.now(ZONE);
        LocalDate yesterday = today.minusDays(1);
        String yesterdayPayment = paidPayment(MERCHANT_ID, 1_000);
        shiftPayment(yesterdayPayment, yesterday.atTime(23, 59, 59).atZone(ZONE));
        String todayPayment = paidPayment(MERCHANT_ID, 2_000);
        shiftPayment(todayPayment, today.atTime(0, 0, 1).atZone(ZONE));

        Session admin = login("admin", "admin-pass");

        List<Map<String, Object>> todayRows = items("/api/console/payments?from=" + today + "&to=" + today, admin);
        assertEquals(1, todayRows.size(), "零点零一分那笔属于今天");
        assertEquals(todayPayment, todayRows.get(0).get("id"));

        List<Map<String, Object>> yesterdayRows =
                items("/api/console/payments?from=" + yesterday + "&to=" + yesterday, admin);
        assertEquals(1, yesterdayRows.size(), "23:59:59 那笔属于昨天");
        assertEquals(yesterdayPayment, yesterdayRows.get(0).get("id"));

        assertEquals(
                2,
                items("/api/console/payments?from=" + yesterday + "&to=" + today, admin)
                        .size(),
                "跨两天含两端");
    }

    @Test
    @DisplayName("日界按对账时区：上海 00:30 的支付算今天，不落到 UTC 的昨天")
    @SuppressWarnings("unchecked")
    void usesReconciliationZone() {
        LocalDate today = LocalDate.now(ZONE);
        String paymentId = paidPayment(MERCHANT_ID, 3_000);
        // 上海今天 00:30 = UTC 昨天 16:30：按 UTC 归日会落到昨天
        shiftPayment(paymentId, today.atTime(0, 30).atZone(ZONE));

        Session admin = login("admin", "admin-pass");

        List<Map<String, Object>> todayRows = items("/api/console/payments?from=" + today + "&to=" + today, admin);
        assertEquals(1, todayRows.size());
        assertEquals(paymentId, todayRows.get(0).get("id"));

        List<Map<String, Object>> yesterdayRows =
                items("/api/console/payments?from=" + today.minusDays(1) + "&to=" + today.minusDays(1), admin);
        assertTrue(yesterdayRows.isEmpty(), "同一笔支付不能同时落在两天");
    }

    @Test
    @DisplayName("区间与 status 可组合；只给一端时另一端不设边界")
    @SuppressWarnings("unchecked")
    void combinesWithStatusAndAllowsOpenEnds() {
        LocalDate today = LocalDate.now(ZONE);
        String paid = paidPayment(MERCHANT_ID, 4_000);
        shiftPayment(paid, today.atTime(10, 0).atZone(ZONE));
        String failed = createdPayment(MERCHANT_ID, 5_000);
        markFailed(failed);
        shiftPayment(failed, today.atTime(11, 0).atZone(ZONE));
        String old = paidPayment(MERCHANT_ID, 6_000);
        shiftPayment(old, today.minusDays(10).atTime(10, 0).atZone(ZONE));

        Session admin = login("admin", "admin-pass");

        List<Map<String, Object>> failedToday =
                items("/api/console/payments?from=" + today + "&to=" + today + "&status=FAILED", admin);
        assertEquals(1, failedToday.size(), "区间与状态同时生效");
        assertEquals(failed, failedToday.get(0).get("id"));

        assertEquals(2, items("/api/console/payments?from=" + today, admin).size(), "只给 from 时上限不设边界，但下限前的旧单要被排除");
        assertEquals(3, items("/api/console/payments?to=" + today, admin).size(), "只给 to 时下限不设边界，含十天前那笔");
    }

    @Test
    @DisplayName("退款列表按退款自身的创建日收窄，与 paymentId 可组合")
    @SuppressWarnings("unchecked")
    void filtersRefundsByOwnCreatedDay() {
        LocalDate today = LocalDate.now(ZONE);
        String paymentId = paidPayment(MERCHANT_ID, 9_000);
        shiftPayment(paymentId, today.minusDays(3).atTime(10, 0).atZone(ZONE));
        String early = refund(paymentId, 1_000);
        shiftRefund(early, today.minusDays(3).atTime(11, 0).atZone(ZONE));
        String recent = refund(paymentId, 2_000);
        shiftRefund(recent, today.atTime(9, 0).atZone(ZONE));
        // 另一笔支付的当天退款，不得混进 paymentId 收窄的结果
        String otherPayment = paidPayment(MERCHANT_ID, 9_000);
        shiftPayment(otherPayment, today.atTime(8, 0).atZone(ZONE));
        String otherRefund = refund(otherPayment, 500);
        shiftRefund(otherRefund, today.atTime(9, 30).atZone(ZONE));

        Session admin = login("admin", "admin-pass");

        List<Map<String, Object>> todayRefunds = items("/api/console/refunds?from=" + today + "&to=" + today, admin);
        assertEquals(2, todayRefunds.size(), "退款按退款日归集，不跟支付日");
        List<Object> ids = todayRefunds.stream().map(r -> r.get("id")).toList();
        assertTrue(ids.contains(recent) && ids.contains(otherRefund));

        List<Map<String, Object>> narrowed =
                items("/api/console/refunds?from=" + today + "&to=" + today + "&paymentId=" + paymentId, admin);
        assertEquals(1, narrowed.size(), "区间与 paymentId 可组合");
        assertEquals(recent, narrowed.get(0).get("id"));

        assertEquals(
                1,
                items("/api/console/refunds?from=" + today.minusDays(3) + "&to=" + today.minusDays(3), admin)
                        .size(),
                "三天前那笔在它自己的日子里");
    }

    @Test
    @DisplayName("from 晚于 to 返回 400，两个列表行为一致")
    void rejectsInvertedRange() {
        Session admin = login("admin", "admin-pass");
        LocalDate today = LocalDate.now(ZONE);
        String bad = "?from=" + today + "&to=" + today.minusDays(1);

        assertEquals(
                400,
                get("/api/console/payments" + bad, admin.cookieHeader())
                        .getStatusCode()
                        .value());
        assertEquals(
                400,
                get("/api/console/refunds" + bad, admin.cookieHeader())
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("区间过滤仍然按登录商户切片，未登录 401")
    @SuppressWarnings("unchecked")
    void keepsMerchantScope() {
        LocalDate today = LocalDate.now(ZONE);
        String own = paidPayment(MERCHANT_ID, 1_100);
        shiftPayment(own, today.atTime(10, 0).atZone(ZONE));
        String other = paidPayment(OTHER_MERCHANT_ID, 2_200);
        shiftPayment(other, today.atTime(10, 0).atZone(ZONE));

        Session merchant = login(MERCHANT_USER, PASSWORD);
        List<Map<String, Object>> rows = items("/api/console/payments?from=" + today + "&to=" + today, merchant);
        assertEquals(1, rows.size(), "商户用户只看到本商户的");
        assertEquals(own, rows.get(0).get("id"));

        assertEquals(
                401,
                get("/api/console/payments?from=" + today + "&to=" + today, null)
                        .getStatusCode()
                        .value());
    }

    private String createdPayment(String merchantId, long amountMinor) {
        return payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                merchantId, unique("M"), Money.ofMinor(amountMinor, CNY), "区间过滤测试", unique("IDEM")));
    }

    private String paidPayment(String merchantId, long amountMinor) {
        String id = createdPayment(merchantId, amountMinor);
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        return id;
    }

    private String refund(String paymentId, long amountMinor) {
        return payments.refund(new PaymentApplicationService.RefundCommand(
                null, paymentId, Money.ofMinor(amountMinor, CNY), unique("RIDEM"), "区间过滤测试"));
    }

    private void markFailed(String paymentId) {
        jdbc.sql("UPDATE payment_order SET status = 'FAILED', updated_at = now() WHERE id = :id")
                .param("id", paymentId)
                .update();
    }

    private void shiftPayment(String paymentId, ZonedDateTime createdAt) {
        jdbc.sql("UPDATE payment_order SET created_at = :createdAt WHERE id = :id")
                .param("createdAt", Timestamp.from(createdAt.toInstant()))
                .param("id", paymentId)
                .update();
    }

    private void shiftRefund(String refundId, ZonedDateTime createdAt) {
        jdbc.sql("UPDATE refund_order SET created_at = :createdAt WHERE id = :id")
                .param("createdAt", Timestamp.from(createdAt.toInstant()))
                .param("id", refundId)
                .update();
    }

    private void seedMerchant(String id, String code, String name) {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", id)
                .param("code", code)
                .param("name", name)
                .update();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> items(String path, Session session) {
        ResponseEntity<Map> response =
                rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(session.cookieHeader())), Map.class);
        assertEquals(200, response.getStatusCode().value(), "列表查询应成功: " + path);
        Map<String, Object> body = response.getBody();
        assertTrue(body != null && body.get("items") != null, "响应必须带 items: " + path);
        return (List<Map<String, Object>>) body.get("items");
    }

    private ResponseEntity<String> get(String path, String cookie) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), String.class);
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
                response.getStatusCode().value(), cookieHeader(cookies), cookies.getOrDefault("XSRF-TOKEN", token));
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
        if (body.charAt(start) == '"') {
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

    private record Session(int status, String cookieHeader, String csrfToken) {}
}
