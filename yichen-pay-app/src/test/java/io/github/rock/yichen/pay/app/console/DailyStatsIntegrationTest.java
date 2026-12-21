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
 * 按日趋势（ADR 0068）：日界跟对账时区、空日补 0、支付三个成功状态都计入实收、退款按退款自身的日归日。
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
class DailyStatsIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String MERCHANT_ID = "MRC-STATS";
    private static final String OTHER_MERCHANT_ID = "MRC-STATS-OTHER";
    private static final String MERCHANT_USER = "statsUser";
    private static final String PASSWORD = "pass-123";
    private static final String ENDPOINT = "/api/console/stats/daily";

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
        // 按日聚合是全表口径，类内各用例必须从空库开始，否则上一例的日期会污染本例的断言
        jdbc.sql("DELETE FROM refund_order").update();
        jdbc.sql("DELETE FROM payment_order").update();
        seedMerchant(MERCHANT_ID, "stats", "统计商户");
        seedMerchant(OTHER_MERCHANT_ID, "stats-other", "统计他商户");
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-STATS")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("三天区间：失败单只进失败、退过款的支付仍算实收、空日补 0")
    @SuppressWarnings("unchecked")
    void aggregatesByDayAndFillsEmptyDays() {
        LocalDate day1 = LocalDate.now(ZONE).minusDays(2);
        LocalDate day2 = day1.plusDays(1);
        LocalDate day3 = day1.plusDays(2);

        String a = paidPayment(MERCHANT_ID, 5_000);
        String b = paidPayment(MERCHANT_ID, 12_000);
        shiftPayment(a, day1);
        shiftPayment(b, day1);
        String failed = createdPayment(MERCHANT_ID, 9_900);
        markFailed(failed);
        shiftPayment(failed, day1);

        String c = paidPayment(MERCHANT_ID, 8_000);
        shiftPayment(c, day3);
        String refund = refund(c, 3_000);
        shiftRefund(refund, day3);

        Session admin = login("admin", "admin-pass");
        Map<String, Object> view = getJson(rangeQuery(day1, day3), admin.cookieHeader());

        assertEquals(day1.toString(), view.get("from"));
        assertEquals(day3.toString(), view.get("to"));
        List<Map<String, Object>> days = (List<Map<String, Object>>) view.get("days");
        assertEquals(3, days.size(), "区间连续，空日也要有一行");
        assertEquals(
                List.of(day1.toString(), day2.toString(), day3.toString()),
                days.stream().map(d -> (String) d.get("date")).toList());

        Map<String, Object> first = days.get(0);
        assertEquals(2, num(first.get("paidCount")));
        assertEquals(17_000, num(first.get("paidMinor")));
        assertEquals(1, num(first.get("failedCount")), "失败单只计失败笔数，不进实收");
        assertEquals(0, num(first.get("refundedCount")));

        Map<String, Object> empty = days.get(1);
        assertEquals(0, num(empty.get("paidCount")), "中间那天没有数据，补 0 而不是缺行");
        assertEquals(0, num(empty.get("paidMinor")));
        assertEquals(0, num(empty.get("failedCount")));
        assertEquals(0, num(empty.get("refundedCount")));
        assertEquals(0, num(empty.get("refundedMinor")));

        Map<String, Object> last = days.get(2);
        assertEquals(1, num(last.get("paidCount")));
        assertEquals(8_000, num(last.get("paidMinor")), "退过款的支付仍算实收，退款单列");
        assertEquals(1, num(last.get("refundedCount")));
        assertEquals(3_000, num(last.get("refundedMinor")));
    }

    @Test
    @DisplayName("日界按对账时区：上海零点后半小时的支付算今天，不算 UTC 的昨天")
    @SuppressWarnings("unchecked")
    void usesReconciliationZoneForDayBoundary() {
        LocalDate today = LocalDate.now(ZONE);
        String paymentId = paidPayment(MERCHANT_ID, 4_200);
        // 上海时间今天 00:30 = UTC 昨天 16:30：按 UTC 归日会落到昨天
        shiftPaymentTo(paymentId, today.atTime(0, 30).atZone(ZONE));

        Session admin = login("admin", "admin-pass");

        List<Map<String, Object>> todayRows = ((List<Map<String, Object>>)
                getJson(rangeQuery(today, today), admin.cookieHeader()).get("days"));
        assertEquals(1, todayRows.size());
        assertEquals(1, num(todayRows.get(0).get("paidCount")));
        assertEquals(4_200, num(todayRows.get(0).get("paidMinor")));

        LocalDate yesterday = today.minusDays(1);
        List<Map<String, Object>> yesterdayRows = (List<Map<String, Object>>)
                getJson(rangeQuery(yesterday, yesterday), admin.cookieHeader()).get("days");
        assertEquals(0, num(yesterdayRows.get(0).get("paidCount")), "同一笔支付不能同时落在两天");
    }

    @Test
    @DisplayName("商户用户只看本商户；管理员可传 merchantId 收窄")
    @SuppressWarnings("unchecked")
    void scopesByMerchant() {
        LocalDate today = LocalDate.now(ZONE);
        String own = paidPayment(MERCHANT_ID, 7_000);
        shiftPayment(own, today);
        String other = paidPayment(OTHER_MERCHANT_ID, 20_000);
        shiftPayment(other, today);

        Session merchant = login(MERCHANT_USER, PASSWORD);
        Map<String, Object> merchantView = getJson(rangeQuery(today, today), merchant.cookieHeader());
        List<Map<String, Object>> merchantDays = (List<Map<String, Object>>) merchantView.get("days");
        assertEquals(1, num(merchantDays.get(0).get("paidCount")), "商户用户只看到本商户那一笔");
        assertEquals(7_000, num(merchantDays.get(0).get("paidMinor")));

        Session admin = login("admin", "admin-pass");
        List<Map<String, Object>> adminDays = (List<Map<String, Object>>)
                getJson(rangeQuery(today, today), admin.cookieHeader()).get("days");
        assertEquals(2, num(adminDays.get(0).get("paidCount")), "管理员默认全平台");
        assertEquals(27_000, num(adminDays.get(0).get("paidMinor")));

        List<Map<String, Object>> narrowed = (List<Map<String, Object>>)
                getJson(rangeQuery(today, today) + "&merchantId=" + MERCHANT_ID, admin.cookieHeader())
                        .get("days");
        assertEquals(1, num(narrowed.get(0).get("paidCount")));
        assertEquals(7_000, num(narrowed.get(0).get("paidMinor")));

        // 商户用户传别人的 merchantId 也无效，tenantScope 直接覆盖
        List<Map<String, Object>> escalated = (List<Map<String, Object>>)
                getJson(rangeQuery(today, today) + "&merchantId=" + OTHER_MERCHANT_ID, merchant.cookieHeader())
                        .get("days");
        assertEquals(1, num(escalated.get(0).get("paidCount")), "传入的 merchantId 不能越权放大范围");
        assertEquals(7_000, num(escalated.get(0).get("paidMinor")));
    }

    @Test
    @DisplayName("from 晚于 to、区间超过 92 天都返回 400")
    void rejectsInvalidRanges() {
        Session admin = login("admin", "admin-pass");
        LocalDate today = LocalDate.now(ZONE);

        assertEquals(
                400,
                get(rangeQuery(today, today.minusDays(1)), admin.cookieHeader())
                        .getStatusCode()
                        .value(),
                "from 晚于 to 是参数错误");
        assertEquals(
                400,
                get(rangeQuery(today.minusDays(92), today), admin.cookieHeader())
                        .getStatusCode()
                        .value(),
                "93 天超上限");
        assertEquals(
                200,
                get(rangeQuery(today.minusDays(91), today), admin.cookieHeader())
                        .getStatusCode()
                        .value(),
                "92 天是上限内，必须可用");
    }

    @Test
    @DisplayName("未登录读取统计返回 401")
    void rejectsAnonymousRead() {
        LocalDate today = LocalDate.now(ZONE);

        assertEquals(
                401,
                get(rangeQuery(today.minusDays(6), today), null).getStatusCode().value());
    }

    private static String rangeQuery(LocalDate from, LocalDate to) {
        return ENDPOINT + "?from=" + from + "&to=" + to;
    }

    private static long num(Object value) {
        return ((Number) value).longValue();
    }

    private String createdPayment(String merchantId, long amountMinor) {
        return payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                merchantId, unique("M"), Money.ofMinor(amountMinor, CNY), "按日统计测试", unique("IDEM")));
    }

    private String paidPayment(String merchantId, long amountMinor) {
        String id = createdPayment(merchantId, amountMinor);
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        return id;
    }

    private String refund(String paymentId, long amountMinor) {
        return payments.refund(new PaymentApplicationService.RefundCommand(
                null, paymentId, Money.ofMinor(amountMinor, CNY), unique("RIDEM"), "按日统计测试"));
    }

    /** 造失败单：直接改状态，避免依赖假渠道的拒付路径。 */
    private void markFailed(String paymentId) {
        jdbc.sql("UPDATE payment_order SET status = 'FAILED', updated_at = now() WHERE id = :id")
                .param("id", paymentId)
                .update();
    }

    private void shiftPayment(String paymentId, LocalDate date) {
        shiftPaymentTo(paymentId, date.atTime(12, 0).atZone(ZONE));
    }

    private void shiftPaymentTo(String paymentId, ZonedDateTime createdAt) {
        jdbc.sql("UPDATE payment_order SET created_at = :createdAt WHERE id = :id")
                .param("createdAt", Timestamp.from(createdAt.toInstant()))
                .param("id", paymentId)
                .update();
    }

    private void shiftRefund(String refundId, LocalDate date) {
        jdbc.sql("UPDATE refund_order SET created_at = :createdAt WHERE id = :id")
                .param(
                        "createdAt",
                        Timestamp.from(date.atTime(12, 0).atZone(ZONE).toInstant()))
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
    private Map<String, Object> getJson(String path, String cookie) {
        ResponseEntity<Map> response =
                rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value(), "读取按日统计应成功");
        assertTrue(response.getBody() != null, "统计响应体不能为空");
        return response.getBody();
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
