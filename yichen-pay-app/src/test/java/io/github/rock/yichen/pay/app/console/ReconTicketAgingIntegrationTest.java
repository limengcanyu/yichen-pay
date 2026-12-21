package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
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
 * 工单账龄与积压（ADR 0074）：四档固定全量返回、只统计 OPEN、金额取单侧、商户切片。
 *
 * <p>造数据用「相对当前时间」而不是固定 Clock：档位边界是 1 / 3 / 7 天，数据取 2 小时、2 天、5 天、10 天，
 * 离边界足够远，断言不会因执行耗时抖动。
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
class ReconTicketAgingIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String MERCHANT_ID = "MRC-AGING";
    private static final String OTHER_MERCHANT_ID = "MRC-AGING-OTHER";
    private static final String MERCHANT_USER = "reconAgingUser";
    private static final String PASSWORD = "pass-123";
    private static final String ENDPOINT = "/api/console/reconciliation/tickets/aging";

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void seed() {
        jdbc.sql("DELETE FROM recon_diff_ticket").update();
        jdbc.sql("DELETE FROM recon_item").update();
        jdbc.sql("DELETE FROM recon_batch").update();
        seedMerchant(MERCHANT_ID, "aging", "账龄商户");
        seedMerchant(OTHER_MERCHANT_ID, "aging-other", "账龄他商户");
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-AGING")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("四档固定全量返回，金额取单侧：本地优先、渠道独有取渠道、已处理不计")
    @SuppressWarnings("unchecked")
    void bucketsByAgeWithSingleSideAmount() {
        String batch = insertBatch();

        // 2 小时内：本地独有 1000（渠道侧为空 -> 取本地）
        insertTicket(batch, MERCHANT_ID, "LOCAL_ONLY", 1000L, null, "OPEN", 2, ChronoUnit.HOURS);
        // 金额不一致：两侧都有 1200 / 1000 -> 取本地 1200，不相加
        insertTicket(batch, MERCHANT_ID, "AMOUNT_MISMATCH", 1200L, 1000L, "OPEN", 2, ChronoUnit.DAYS);
        // 渠道独有：本地为空 -> 取渠道 500
        insertTicket(batch, MERCHANT_ID, "CHANNEL_ONLY", null, 500L, "OPEN", 5, ChronoUnit.DAYS);
        // 超过 7 天
        insertTicket(batch, MERCHANT_ID, "STATUS_MISMATCH", 3000L, 3000L, "OPEN", 10, ChronoUnit.DAYS);
        // 已处理：账龄没有运营含义，不计
        insertTicket(batch, MERCHANT_ID, "LOCAL_ONLY", 9999L, null, "RESOLVED", 10, ChronoUnit.DAYS);

        Map<String, Object> body =
                getJson(ENDPOINT, login("admin", "admin-pass").cookieHeader());

        assertEquals(4, num(body.get("openTickets")), "已处理的工单不计入积压");
        long oldest = num(body.get("oldestOpenSeconds"));
        assertTrue(oldest > 9 * 86400 && oldest < 11 * 86400, "最老等待约 10 天，实际 " + oldest);

        List<Map<String, Object>> buckets = (List<Map<String, Object>>) body.get("buckets");
        assertEquals(
                List.of("LT_1D", "D1_3", "D3_7", "GT_7"),
                buckets.stream().map(b -> b.get("bucket")).toList(),
                "四档必须固定顺序全量返回");
        assertEquals(1, num(buckets.get(0).get("tickets")));
        assertEquals(1000, num(buckets.get(0).get("amountMinor")), "本地独有取本地侧");
        assertEquals(1, num(buckets.get(1).get("tickets")));
        assertEquals(1200, num(buckets.get(1).get("amountMinor")), "两侧都有时只取本地侧，不能相加成 2200");
        assertEquals(1, num(buckets.get(2).get("tickets")));
        assertEquals(500, num(buckets.get(2).get("amountMinor")), "本地为空时退到渠道侧");
        assertEquals(1, num(buckets.get(3).get("tickets")));
        assertEquals(3000, num(buckets.get(3).get("amountMinor")));
    }

    @Test
    @DisplayName("没有待处理工单时四档为 0，最老等待为 null 而不是 0")
    @SuppressWarnings("unchecked")
    void emptyStateKeepsNullOldest() {
        String batch = insertBatch();
        insertTicket(batch, MERCHANT_ID, "LOCAL_ONLY", 1000L, null, "RESOLVED", 2, ChronoUnit.DAYS);

        Map<String, Object> body =
                getJson(ENDPOINT, login("admin", "admin-pass").cookieHeader());

        assertEquals(0, num(body.get("openTickets")));
        assertNull(body.get("oldestOpenSeconds"), "null 表示没有待处理，0 会被读成刚有一张");
        List<Map<String, Object>> buckets = (List<Map<String, Object>>) body.get("buckets");
        assertEquals(4, buckets.size(), "没有数据也要返回四档，否则分不清「没有」和「没查」");
        assertTrue(buckets.stream().allMatch(b -> num(b.get("tickets")) == 0));
        assertTrue(buckets.stream().allMatch(b -> num(b.get("amountMinor")) == 0));
    }

    @Test
    @DisplayName("商户切片：只统计本商户明细的工单，他人与无主工单只对平台可见")
    void scopesByMerchant() {
        String batch = insertBatch();
        insertTicket(batch, MERCHANT_ID, "LOCAL_ONLY", 1000L, null, "OPEN", 2, ChronoUnit.HOURS);
        insertTicket(batch, OTHER_MERCHANT_ID, "LOCAL_ONLY", 2000L, null, "OPEN", 2, ChronoUnit.HOURS);
        insertTicket(batch, null, "CHANNEL_ONLY", null, 3000L, "OPEN", 2, ChronoUnit.HOURS);

        Map<String, Object> mine =
                getJson(ENDPOINT, login(MERCHANT_USER, PASSWORD).cookieHeader());
        assertEquals(1, num(mine.get("openTickets")), "商户只能看本商户明细的工单");

        Map<String, Object> all = getJson(ENDPOINT, login("admin", "admin-pass").cookieHeader());
        assertEquals(3, num(all.get("openTickets")), "无主工单归平台视角");
    }

    @Test
    @DisplayName("未登录读取账龄返回 401")
    void rejectsAnonymous() {
        assertEquals(401, get(ENDPOINT, null).getStatusCode().value());
    }

    private String insertBatch() {
        LocalDate bizDate = LocalDate.now(ZONE).minusDays(1);
        String id = "RB-" + UUID.randomUUID();
        jdbc.sql(
                        """
                        INSERT INTO recon_batch (id, biz_date, provider, status, total_count, matched_count,
                                                 diff_count, created_at, completed_at)
                        VALUES (:id, :bizDate, 'fake', 'COMPLETED', 1, 0, 1, :createdAt, :createdAt)
                        """)
                .param("id", id)
                .param("bizDate", bizDate)
                .param(
                        "createdAt",
                        Timestamp.from(bizDate.atTime(1, 30).atZone(ZONE).toInstant()))
                .update();
        return id;
    }

    /** {@code age}/{@code unit} 决定工单创建时间早于现在多久；时间在 Java 算好再传，
     * SQL 里写 {@code make_interval(?, ?)} 会因参数类型无法推断直接语法错误。 */
    private void insertTicket(
            String batchId,
            String merchantId,
            String diffType,
            Long localMinor,
            Long channelMinor,
            String status,
            long age,
            ChronoUnit unit) {
        long itemId = jdbc.sql(
                        """
                        INSERT INTO recon_item (batch_id, kind, biz_no, local_amount_minor,
                                                channel_amount_minor, local_status, channel_status, currency,
                                                diff_type, created_at, merchant_id)
                        VALUES (:batchId, 'PAYMENT', :bizNo, :localMinor, :channelMinor, :localStatus, :channelStatus,
                                'CNY', :diffType, now(), :merchantId)
                        RETURNING id
                        """)
                .param("batchId", batchId)
                .param("bizNo", "BIZ-" + UUID.randomUUID())
                .param("localMinor", localMinor)
                .param("channelMinor", channelMinor)
                .param("localStatus", localMinor == null ? null : "SUCCEEDED")
                .param("channelStatus", channelMinor == null ? null : "SUCCEEDED")
                .param("diffType", diffType)
                .param("merchantId", merchantId)
                .query(Long.class)
                .single();
        jdbc.sql(
                        """
                        INSERT INTO recon_diff_ticket (id, batch_id, recon_item_id, diff_type, status, remark,
                                                       created_at, updated_at)
                        VALUES (:id, :batchId, :itemId, :diffType, :status, NULL,
                                :createdAt, now())
                        """)
                .param("id", "RT-" + UUID.randomUUID())
                .param("batchId", batchId)
                .param("itemId", itemId)
                .param("diffType", diffType)
                .param("status", status)
                .param("createdAt", Timestamp.from(Instant.now().minus(age, unit)))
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
        assertEquals(200, response.getStatusCode().value(), "读取账龄应成功");
        assertNotNull(response.getBody(), "账龄响应体不能为空");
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

    private static long num(Object value) {
        return ((Number) value).longValue();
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
        assertTrue(response.getStatusCode().is2xxSuccessful(), "登录应成功");
        return new Session(cookieHeader(cookies));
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

    private record Session(String cookieHeader) {}
}
