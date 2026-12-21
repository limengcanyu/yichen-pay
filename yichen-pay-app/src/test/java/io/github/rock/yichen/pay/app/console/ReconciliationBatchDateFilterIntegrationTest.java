package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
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
 * 批次按业务日过滤（ADR 0071）：{@code bizDate} 是精确单日，管理员与商户视角都要生效，total 一并按过滤后算。
 *
 * <p>直接插 {@code recon_batch} / {@code recon_item}：本用例只验证查询条件，真实对账路径由
 * {@code ReconciliationIntegrationTest} 覆盖。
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
class ReconciliationBatchDateFilterIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String MERCHANT_ID = "MRC-RECON-DATE";
    private static final String OTHER_MERCHANT_ID = "MRC-RECON-DATE-OTHER";
    private static final String MERCHANT_USER = "reconDateUser";
    private static final String PASSWORD = "pass-123";
    private static final String ENDPOINT = "/api/console/reconciliation/batches";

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
        seedMerchant(MERCHANT_ID, "recon-date", "批次过滤商户");
        seedMerchant(OTHER_MERCHANT_ID, "recon-date-other", "批次过滤他商户");
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-RECON-DATE")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("管理员按业务日过滤：只返回那一天，total 也按过滤后算")
    @SuppressWarnings("unchecked")
    void filtersByBizDateForAdmin() {
        LocalDate day1 = LocalDate.now(ZONE).minusDays(2);
        LocalDate day2 = day1.plusDays(1);
        String first = insertBatch(day1, "fake", 2);
        insertItem(first, MERCHANT_ID, "MATCHED");
        insertItem(first, MERCHANT_ID, "LOCAL_ONLY");
        String second = insertBatch(day2, "fake", 1);
        insertItem(second, MERCHANT_ID, "MATCHED");

        Session admin = login("admin", "admin-pass");

        Map<String, Object> all = getJson(ENDPOINT, admin.cookieHeader());
        assertEquals(2, num(all.get("total")), "不传 bizDate 时保持全量");

        Map<String, Object> narrowed = getJson(ENDPOINT + "?bizDate=" + day1, admin.cookieHeader());
        assertEquals(1, num(narrowed.get("total")), "total 必须跟着过滤走，否则前端分页会多出一页空数据");
        List<Map<String, Object>> items = (List<Map<String, Object>>) narrowed.get("items");
        assertEquals(1, items.size());
        assertEquals(first, items.get(0).get("id"));
        assertEquals(day1.toString(), items.get(0).get("bizDate"));

        // 与分页组合：第二页必然是空的，total 仍按过滤后算
        Map<String, Object> beyond = getJson(ENDPOINT + "?bizDate=" + day1 + "&page=1", admin.cookieHeader());
        assertEquals(1, num(beyond.get("total")));
        assertTrue(((List<Map<String, Object>>) beyond.get("items")).isEmpty());
    }

    @Test
    @DisplayName("商户视角按业务日过滤：别人那天的批次不可见")
    @SuppressWarnings("unchecked")
    void filtersByBizDateForMerchant() {
        LocalDate day1 = LocalDate.now(ZONE).minusDays(1);
        LocalDate day2 = LocalDate.now(ZONE);
        String shared = insertBatch(day1, "fake", 2);
        insertItem(shared, MERCHANT_ID, "MATCHED");
        insertItem(shared, OTHER_MERCHANT_ID, "LOCAL_ONLY");
        String foreign = insertBatch(day2, "fake", 1);
        insertItem(foreign, OTHER_MERCHANT_ID, "MATCHED");

        Session merchant = login(MERCHANT_USER, PASSWORD);

        Map<String, Object> ownDay = getJson(ENDPOINT + "?bizDate=" + day1, merchant.cookieHeader());
        assertEquals(1, num(ownDay.get("total")), "含本商户明细的批次可见");
        List<Map<String, Object>> items = (List<Map<String, Object>>) ownDay.get("items");
        assertEquals(1, items.size());
        assertEquals(shared, items.get(0).get("id"));
        assertEquals(1, num(items.get(0).get("totalCount")), "商户视角只数本商户明细");
        assertEquals(1, num(items.get(0).get("matchedCount")), "商户视角汇总按本商户明细重算");
        assertEquals(0, num(items.get(0).get("diffCount")), "别人那笔差异不能算进本商户");

        Map<String, Object> foreignDay = getJson(ENDPOINT + "?bizDate=" + day2, merchant.cookieHeader());
        assertEquals(0, num(foreignDay.get("total")), "没有本商户明细的批次对该商户不可见");
        assertTrue(((List<Map<String, Object>>) foreignDay.get("items")).isEmpty());

        Session admin = login("admin", "admin-pass");
        assertEquals(
                1,
                num(getJson(ENDPOINT + "?bizDate=" + day2, admin.cookieHeader()).get("total")));
    }

    @Test
    @DisplayName("bizDate 格式非法返回 400，未登录返回 401")
    void rejectsBadDateAndAnonymous() {
        Session admin = login("admin", "admin-pass");

        assertEquals(
                400,
                get(ENDPOINT + "?bizDate=2026-13-45", admin.cookieHeader())
                        .getStatusCode()
                        .value(),
                "非法日期由参数绑定直接判错");
        assertEquals(
                400,
                get(ENDPOINT + "?bizDate=yesterday", admin.cookieHeader())
                        .getStatusCode()
                        .value());
        assertEquals(
                401, get(ENDPOINT + "?bizDate=2026-12-20", null).getStatusCode().value());
    }

    private String insertBatch(LocalDate bizDate, String provider, int itemCount) {
        String id = "RB-" + UUID.randomUUID();
        jdbc.sql(
                        """
                        INSERT INTO recon_batch (id, biz_date, provider, status, total_count, matched_count,
                                                 diff_count, created_at, completed_at)
                        VALUES (:id, :bizDate, :provider, 'COMPLETED', :total, :matched, :diff,
                                :createdAt, :createdAt)
                        """)
                .param("id", id)
                .param("bizDate", bizDate)
                .param("provider", provider)
                .param("total", itemCount)
                .param("matched", itemCount)
                .param("diff", 0)
                .param(
                        "createdAt",
                        Timestamp.from(bizDate.atTime(1, 30).atZone(ZONE).toInstant()))
                .update();
        return id;
    }

    private long insertItem(String batchId, String merchantId, String diffType) {
        return jdbc.sql(
                        """
                        INSERT INTO recon_item (batch_id, kind, biz_no, local_amount_minor,
                                                channel_amount_minor, local_status, channel_status, currency,
                                                diff_type, created_at, merchant_id)
                        VALUES (:batchId, 'PAYMENT', :bizNo, 1000, 1000, 'SUCCEEDED', 'SUCCEEDED', 'CNY',
                                :diffType, now(), :merchantId)
                        RETURNING id
                        """)
                .param("batchId", batchId)
                .param("bizNo", "PO-" + UUID.randomUUID())
                .param("diffType", diffType)
                .param("merchantId", merchantId)
                .query(Long.class)
                .single();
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
        assertEquals(200, response.getStatusCode().value(), "读取批次列表应成功");
        assertNotNull(response.getBody(), "批次列表响应体不能为空");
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
