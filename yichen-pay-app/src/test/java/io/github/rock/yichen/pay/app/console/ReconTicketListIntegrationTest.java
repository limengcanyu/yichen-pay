package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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
 * 差异工单独立列表（ADR 0072）：OPEN 优先排序、状态与类型过滤、商户按明细切片、投影字段一次带齐。
 *
 * <p>直接插 {@code recon_batch} / {@code recon_item} / {@code recon_diff_ticket}：本用例验证列表查询，
 * 真实对账与工单生成由 {@code ReconciliationIntegrationTest} 覆盖。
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
class ReconTicketListIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String MERCHANT_ID = "MRC-TICKET";
    private static final String OTHER_MERCHANT_ID = "MRC-TICKET-OTHER";
    private static final String MERCHANT_USER = "reconTicketUser";
    private static final String PASSWORD = "pass-123";
    private static final String ENDPOINT = "/api/console/reconciliation/tickets";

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
        seedMerchant(MERCHANT_ID, "ticket", "工单商户");
        seedMerchant(OTHER_MERCHANT_ID, "ticket-other", "工单他商户");
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-TICKET")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("管理员全量：OPEN 排在最前，投影带出业务日、渠道与两侧金额")
    @SuppressWarnings("unchecked")
    void listsOpenFirstForAdmin() {
        LocalDate day1 = LocalDate.now(ZONE).minusDays(2);
        LocalDate day2 = day1.plusDays(1);
        String batchA = insertBatch(day1, "fake", 2);
        String batchB = insertBatch(day2, "stripe", 1);

        long localOnlyItem = insertItem(batchA, "PAYMENT", MERCHANT_ID, "LOCAL_ONLY", 1000L, null);
        long mismatchItem = insertItem(batchA, "PAYMENT", MERCHANT_ID, "AMOUNT_MISMATCH", 1200L, 1000L);
        long channelOnlyItem = insertItem(batchB, "REFUND", null, "CHANNEL_ONLY", null, 500L);

        // 时间顺序：open 早、resolved 中、open 晚 -> OPEN 贪先，先内部再按时间倒序
        String earlyOpen = insertTicket(batchA, localOnlyItem, "LOCAL_ONLY", "OPEN", null, day1, 1);
        String resolved = insertTicket(batchA, mismatchItem, "AMOUNT_MISMATCH", "RESOLVED", "已补账", day1, 2);
        String lateOpen = insertTicket(batchB, channelOnlyItem, "CHANNEL_ONLY", "OPEN", null, day2, 3);

        Map<String, Object> page =
                getJson(ENDPOINT, login("admin", "admin-pass").cookieHeader());

        assertEquals(3, num(page.get("total")));
        List<Map<String, Object>> items = (List<Map<String, Object>>) page.get("items");
        assertEquals(3, items.size());
        assertEquals(
                List.of(lateOpen, earlyOpen, resolved),
                items.stream().map(row -> row.get("id")).toList(),
                "OPEN 必须在前面，族内按创建时间倒序");

        Map<String, Object> first = items.get(0);
        assertEquals(batchB, first.get("batchId"));
        assertEquals(day2.toString(), first.get("bizDate"));
        assertEquals("stripe", first.get("provider"));
        assertEquals("REFUND", first.get("kind"));
        assertEquals("CHANNEL_ONLY", first.get("diffType"));
        assertEquals("OPEN", first.get("status"));
        assertNull(first.get("merchantId"), "渠道独有且无本地单的流水没有商户");
        assertNull(first.get("localAmountMinor"), "本地侧的金额为空，前端不能当 0");
        assertEquals(500, num(first.get("channelAmountMinor")));

        Map<String, Object> third = items.get(2);
        assertEquals("RESOLVED", third.get("status"));
        assertEquals("已补账", third.get("remark"));
        assertEquals(1200, num(third.get("localAmountMinor")));
        assertEquals(1000, num(third.get("channelAmountMinor")));
    }

    @Test
    @DisplayName("状态与差异类型过滤各自生效且可叠加，total 跟着走")
    void filtersByStatusAndDiffType() {
        LocalDate day = LocalDate.now(ZONE).minusDays(1);
        String batch = insertBatch(day, "fake", 3);
        insertTicket(
                batch,
                insertItem(batch, "PAYMENT", MERCHANT_ID, "LOCAL_ONLY", 1000L, null),
                "LOCAL_ONLY",
                "OPEN",
                null,
                day,
                1);
        insertTicket(
                batch,
                insertItem(batch, "PAYMENT", MERCHANT_ID, "AMOUNT_MISMATCH", 1200L, 1000L),
                "AMOUNT_MISMATCH",
                "OPEN",
                null,
                day,
                2);
        insertTicket(
                batch,
                insertItem(batch, "PAYMENT", MERCHANT_ID, "AMOUNT_MISMATCH", 900L, 800L),
                "AMOUNT_MISMATCH",
                "RESOLVED",
                "渠道补扣",
                day,
                3);

        Session admin = login("admin", "admin-pass");
        assertEquals(
                2, num(getJson(ENDPOINT + "?status=OPEN", admin.cookieHeader()).get("total")));
        assertEquals(
                1,
                num(getJson(ENDPOINT + "?status=RESOLVED", admin.cookieHeader()).get("total")));
        assertEquals(
                1,
                num(getJson(ENDPOINT + "?diffType=LOCAL_ONLY", admin.cookieHeader())
                        .get("total")));
        assertEquals(
                2,
                num(getJson(ENDPOINT + "?diffType=AMOUNT_MISMATCH", admin.cookieHeader())
                        .get("total")));
        assertEquals(
                1,
                num(getJson(ENDPOINT + "?status=OPEN&diffType=AMOUNT_MISMATCH", admin.cookieHeader())
                        .get("total")));
        assertEquals(
                0,
                num(getJson(ENDPOINT + "?status=OPEN&diffType=STATUS_MISMATCH", admin.cookieHeader())
                        .get("total")),
                "叠加过滤后无命中必须是 0，而不是退回全量");
        assertEquals(
                0,
                num(getJson(ENDPOINT + "?status=WHATEVER", admin.cookieHeader()).get("total")),
                "未知状态按空值处理，不报错也不回确全量");
    }

    @Test
    @DisplayName("商户切片：只看到本商户明细的工单，他人与无主流水不可见")
    @SuppressWarnings("unchecked")
    void scopesTicketsByMerchant() {
        LocalDate day = LocalDate.now(ZONE).minusDays(1);
        String shared = insertBatch(day, "fake", 2);
        String ownTicket = insertTicket(
                shared,
                insertItem(shared, "PAYMENT", MERCHANT_ID, "LOCAL_ONLY", 1000L, null),
                "LOCAL_ONLY",
                "OPEN",
                null,
                day,
                1);
        insertTicket(
                shared,
                insertItem(shared, "PAYMENT", OTHER_MERCHANT_ID, "LOCAL_ONLY", 2000L, null),
                "LOCAL_ONLY",
                "OPEN",
                null,
                day,
                2);
        String orphanTicket = insertTicket(
                shared,
                insertItem(shared, "PAYMENT", null, "CHANNEL_ONLY", null, 3000L),
                "CHANNEL_ONLY",
                "OPEN",
                null,
                day,
                3);

        Map<String, Object> mine =
                getJson(ENDPOINT, login(MERCHANT_USER, PASSWORD).cookieHeader());
        assertEquals(1, num(mine.get("total")), "商户只能看本商户明细的工单");
        List<Map<String, Object>> items = (List<Map<String, Object>>) mine.get("items");
        assertEquals(1, items.size());
        assertEquals(ownTicket, items.get(0).get("id"));

        Session admin = login("admin", "admin-pass");
        Map<String, Object> all = getJson(ENDPOINT, admin.cookieHeader());
        assertEquals(3, num(all.get("total")), "无主流水归平台视角");
        List<String> ids = ((List<Map<String, Object>>) all.get("items"))
                .stream().map(row -> (String) row.get("id")).toList();
        assertTrue(ids.contains(orphanTicket));
    }

    @Test
    @DisplayName("未登录读取工单列表返回 401")
    void rejectsAnonymous() {
        assertEquals(401, get(ENDPOINT, null).getStatusCode().value());
    }

    private String insertBatch(LocalDate bizDate, String provider, int diffCount) {
        String id = "RB-" + UUID.randomUUID();
        int matched = 0;
        int diff = diffCount;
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
                .param("total", matched + diff)
                .param("matched", matched)
                .param("diff", diff)
                .param(
                        "createdAt",
                        Timestamp.from(bizDate.atTime(1, 30).atZone(ZONE).toInstant()))
                .update();
        return id;
    }

    private long insertItem(
            String batchId, String kind, String merchantId, String diffType, Long localMinor, Long channelMinor) {
        return jdbc.sql(
                        """
                        INSERT INTO recon_item (batch_id, kind, biz_no, local_amount_minor,
                                                channel_amount_minor, local_status, channel_status, currency,
                                                diff_type, created_at, merchant_id)
                        VALUES (:batchId, :kind, :bizNo, :localMinor, :channelMinor, :localStatus, :channelStatus,
                                'CNY', :diffType, now(), :merchantId)
                        RETURNING id
                        """)
                .param("batchId", batchId)
                .param("kind", kind)
                .param("bizNo", "BIZ-" + UUID.randomUUID())
                .param("localMinor", localMinor)
                .param("channelMinor", channelMinor)
                .param("localStatus", localMinor == null ? null : "SUCCEEDED")
                .param("channelStatus", channelMinor == null ? null : "SUCCEEDED")
                .param("diffType", diffType)
                .param("merchantId", merchantId)
                .query(Long.class)
                .single();
    }

    /** {@code hourOffset} 只用于控制创建先后，不影响业务日（业务日在批次上）。 */
    private String insertTicket(
            String batchId,
            long itemId,
            String diffType,
            String status,
            String remark,
            LocalDate bizDate,
            int hourOffset) {
        String id = "RT-" + UUID.randomUUID();
        Timestamp createdAt = Timestamp.from(
                bizDate.plusDays(hourOffset).atTime(1, 0).atZone(ZONE).toInstant());
        jdbc.sql(
                        """
                        INSERT INTO recon_diff_ticket (id, batch_id, recon_item_id, diff_type, status, remark,
                                                       created_at, updated_at)
                        VALUES (:id, :batchId, :itemId, :diffType, :status, :remark, :createdAt, :createdAt)
                        """)
                .param("id", id)
                .param("batchId", batchId)
                .param("itemId", itemId)
                .param("diffType", diffType)
                .param("status", status)
                .param("remark", remark)
                .param("createdAt", createdAt)
                .update();
        return id;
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
        assertEquals(200, response.getStatusCode().value(), "读取工单列表应成功");
        assertNotNull(response.getBody(), "工单列表响应体不能为空");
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
