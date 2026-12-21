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
 * 对账差异按日趋势（ADR 0070）：按 biz_date 归日、零差异批次也出现、工单是当前快照、商户切片按明细归属。
 *
 * <p>直接插 {@code recon_batch} / {@code recon_item} / {@code recon_diff_ticket}：要精确控制四种差异类型与
 * 工单状态的组合，走真实对账得先造渠道流水，代价远大于收益；真实路径由已有 {@code ReconciliationIntegrationTest}
 * 覆盖。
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
class ReconciliationDailyIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String MERCHANT_ID = "MRC-RECON-DAILY";
    private static final String OTHER_MERCHANT_ID = "MRC-RECON-DAILY-OTHER";
    private static final String MERCHANT_USER = "reconDailyUser";
    private static final String PASSWORD = "pass-123";
    private static final String ENDPOINT = "/api/console/reconciliation/daily";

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
        // 按日聚合是全表口径，类内各用例必须从空库开始；先删工单再删明细（FK 无级联）
        jdbc.sql("DELETE FROM recon_diff_ticket").update();
        jdbc.sql("DELETE FROM recon_item").update();
        jdbc.sql("DELETE FROM recon_batch").update();
        seedMerchant(MERCHANT_ID, "recon-daily", "对账趋势商户");
        seedMerchant(OTHER_MERCHANT_ID, "recon-daily-other", "对账趋势他商户");
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-RECON-DAILY")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("两天数据各自聚合：四种差异分列、空日补 0、区间连续")
    @SuppressWarnings("unchecked")
    void aggregatesByBizDateAndFillsEmptyDays() {
        LocalDate day1 = LocalDate.now(ZONE).minusDays(2);
        LocalDate day2 = day1.plusDays(1);
        LocalDate day3 = day1.plusDays(2);

        String first = insertBatch(day1, "fake", 5);
        insertItem(first, MERCHANT_ID, "PAYMENT", "MATCHED");
        insertItem(first, MERCHANT_ID, "PAYMENT", "MATCHED");
        insertItem(first, MERCHANT_ID, "PAYMENT", "LOCAL_ONLY");
        insertItem(first, MERCHANT_ID, "PAYMENT", "CHANNEL_ONLY");
        insertItem(first, MERCHANT_ID, "REFUND", "AMOUNT_MISMATCH");

        String last = insertBatch(day3, "fake", 2);
        insertItem(last, MERCHANT_ID, "PAYMENT", "STATUS_MISMATCH");
        insertItem(last, MERCHANT_ID, "REFUND", "STATUS_MISMATCH");

        Session admin = login("admin", "admin-pass");
        Map<String, Object> view = getJson(rangeQuery(day1, day3), admin.cookieHeader());

        assertEquals(day1.toString(), view.get("from"));
        assertEquals(day3.toString(), view.get("to"));
        List<Map<String, Object>> days = (List<Map<String, Object>>) view.get("days");
        assertEquals(3, days.size(), "区间连续，空日也要有一行");
        assertEquals(
                List.of(day1.toString(), day2.toString(), day3.toString()),
                days.stream().map(d -> (String) d.get("date")).toList());

        Map<String, Object> firstRow = days.get(0);
        assertEquals(1, num(firstRow.get("batches")));
        assertEquals(2, num(firstRow.get("matched")));
        assertEquals(1, num(firstRow.get("localOnly")));
        assertEquals(1, num(firstRow.get("channelOnly")));
        assertEquals(1, num(firstRow.get("amountMismatch")));
        assertEquals(0, num(firstRow.get("statusMismatch")), "类型不能串列");
        assertEquals(0, num(firstRow.get("openTickets")));

        Map<String, Object> empty = days.get(1);
        assertEquals(0, num(empty.get("batches")), "中间那天没跑对账，补 0 而不是缺行");
        assertEquals(0, num(empty.get("matched")));
        assertEquals(0, num(empty.get("localOnly")));

        Map<String, Object> lastRow = days.get(2);
        assertEquals(1, num(lastRow.get("batches")));
        assertEquals(0, num(lastRow.get("matched")));
        assertEquals(2, num(lastRow.get("statusMismatch")));
    }

    @Test
    @DisplayName("零差异的批次也要出现：跑了对账一条不差，与没跑对账是两件事")
    @SuppressWarnings("unchecked")
    void keepsZeroDiffBatchVisible() {
        LocalDate today = LocalDate.now(ZONE);
        insertBatch(today, "fake", 0);

        Session admin = login("admin", "admin-pass");
        List<Map<String, Object>> days = (List<Map<String, Object>>)
                getJson(rangeQuery(today, today), admin.cookieHeader()).get("days");

        assertEquals(1, days.size());
        assertEquals(1, num(days.get(0).get("batches")), "空明细批次不能被左连接丢掉");
        assertEquals(0, num(days.get(0).get("matched")));
        assertEquals(0, num(days.get(0).get("localOnly")));
    }

    @Test
    @DisplayName("工单只数当日仍 OPEN 的：RESOLVED 的不计，且不放大明细计数")
    @SuppressWarnings("unchecked")
    void countsOnlyOpenTicketsWithoutInflatingItems() {
        LocalDate today = LocalDate.now(ZONE);
        String batch = insertBatch(today, "fake", 3);
        long openItem = insertItem(batch, MERCHANT_ID, "PAYMENT", "LOCAL_ONLY");
        long resolvedItem = insertItem(batch, MERCHANT_ID, "PAYMENT", "CHANNEL_ONLY");
        insertItem(batch, MERCHANT_ID, "PAYMENT", "MATCHED");

        insertTicket(batch, openItem, "LOCAL_ONLY", "OPEN");
        insertTicket(batch, resolvedItem, "CHANNEL_ONLY", "RESOLVED");
        // 同一明细两张工单：工单数不能把明细计数抬上去
        insertTicket(batch, openItem, "LOCAL_ONLY", "OPEN");

        Session admin = login("admin", "admin-pass");
        Map<String, Object> row = ((List<Map<String, Object>>)
                        getJson(rangeQuery(today, today), admin.cookieHeader()).get("days"))
                .get(0);

        assertEquals(1, num(row.get("batches")));
        assertEquals(1, num(row.get("matched")), "三表连一次会按工单数放大，这里必须还是 1");
        assertEquals(1, num(row.get("localOnly")));
        assertEquals(1, num(row.get("channelOnly")));
        assertEquals(2, num(row.get("openTickets")), "只数 OPEN，RESOLVED 不计");
    }

    @Test
    @DisplayName("商户切片：条数按本商户明细、批次只数含本商户明细的批次")
    @SuppressWarnings("unchecked")
    void scopesByMerchant() {
        LocalDate today = LocalDate.now(ZONE);

        String ownOnly = insertBatch(today, "fake", 2);
        insertItem(ownOnly, MERCHANT_ID, "PAYMENT", "MATCHED");
        insertItem(ownOnly, MERCHANT_ID, "PAYMENT", "LOCAL_ONLY");

        String mixed = insertBatch(today, "stripe", 3);
        insertItem(mixed, MERCHANT_ID, "PAYMENT", "CHANNEL_ONLY");
        insertItem(mixed, OTHER_MERCHANT_ID, "PAYMENT", "MATCHED");
        long otherItem = insertItem(mixed, OTHER_MERCHANT_ID, "PAYMENT", "AMOUNT_MISMATCH");
        insertTicket(mixed, otherItem, "AMOUNT_MISMATCH", "OPEN");

        String foreignOnly = insertBatch(today.minusDays(1), "fake", 1);
        insertItem(foreignOnly, OTHER_MERCHANT_ID, "PAYMENT", "LOCAL_ONLY");

        Session merchant = login(MERCHANT_USER, PASSWORD);
        Map<String, Object> view = getJson(rangeQuery(today.minusDays(1), today), merchant.cookieHeader());
        List<Map<String, Object>> days = (List<Map<String, Object>>) view.get("days");
        assertEquals(2, days.size());

        assertEquals(0, num(days.get(0).get("batches")), "前一天只有一个别人的批次，对本商户应完全不可见（内连接而不是左连接）");
        assertEquals(0, num(days.get(0).get("localOnly")), "别人的明细不能出现在本商户的趋势里");

        Map<String, Object> todayRow = days.get(1);
        assertEquals(2, num(todayRow.get("batches")), "两批都含本商户明细");
        assertEquals(1, num(todayRow.get("matched")));
        assertEquals(1, num(todayRow.get("localOnly")));
        assertEquals(1, num(todayRow.get("channelOnly")));
        assertEquals(0, num(todayRow.get("amountMismatch")), "别人那笔金额不符不能串进本商户");
        assertEquals(0, num(todayRow.get("openTickets")), "别人的工单同样不计");

        Session admin = login("admin", "admin-pass");
        List<Map<String, Object>> adminDays =
                (List<Map<String, Object>>) getJson(rangeQuery(today.minusDays(1), today), admin.cookieHeader())
                        .get("days");
        assertEquals(1, num(adminDays.get(0).get("batches")), "管理员看到前一天那个批次");
        assertEquals(1, num(adminDays.get(0).get("localOnly")), "别人的明细管理员能看到");
        assertEquals(2, num(adminDays.get(1).get("batches")));
        assertEquals(2, num(adminDays.get(1).get("matched")), "管理员视角明细条数按全平台算");
        assertEquals(1, num(adminDays.get(1).get("amountMismatch")));
        assertEquals(1, num(adminDays.get(1).get("openTickets")), "管理员能看到所有人的工单");

        List<Map<String, Object>> narrowed = (List<Map<String, Object>>)
                getJson(rangeQuery(today, today) + "&merchantId=" + OTHER_MERCHANT_ID, admin.cookieHeader())
                        .get("days");
        assertEquals(1, num(narrowed.get(0).get("batches")), "管理员可传 merchantId 收窄");
        assertEquals(1, num(narrowed.get(0).get("matched")));

        // 商户用户传别人的 merchantId 也无效，tenantScope 直接覆盖
        List<Map<String, Object>> escalated = (List<Map<String, Object>>)
                getJson(rangeQuery(today, today) + "&merchantId=" + OTHER_MERCHANT_ID, merchant.cookieHeader())
                        .get("days");
        assertEquals(2, num(escalated.get(0).get("batches")), "传入的 merchantId 不能越权放大范围");
        assertEquals(0, num(escalated.get(0).get("amountMismatch")));
    }

    @Test
    @DisplayName("from 晚于 to、区间超过 92 天都返回 400，92 天可用")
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
    @DisplayName("未登录读取对账趋势返回 401")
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

    /** 插入一个批次；{@code itemCount} 只用于满足 {@code matched + diff = total} 约束。 */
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

    private long insertItem(String batchId, String merchantId, String kind, String diffType) {
        return jdbc.sql(
                        """
                        INSERT INTO recon_item (batch_id, kind, biz_no, local_amount_minor,
                                                channel_amount_minor, local_status, channel_status, currency,
                                                diff_type, created_at, merchant_id)
                        VALUES (:batchId, :kind, :bizNo, 1000, 1000, 'SUCCEEDED', 'SUCCEEDED', 'CNY',
                                :diffType, now(), :merchantId)
                        RETURNING id
                        """)
                .param("batchId", batchId)
                .param("kind", kind)
                .param("bizNo", "PO-" + UUID.randomUUID())
                .param("diffType", diffType)
                .param("merchantId", merchantId)
                .query(Long.class)
                .single();
    }

    private void insertTicket(String batchId, long itemId, String diffType, String status) {
        jdbc.sql(
                        """
                        INSERT INTO recon_diff_ticket (id, batch_id, recon_item_id, diff_type, status, remark,
                                                       created_at, updated_at)
                        VALUES (:id, :batchId, :itemId, :diffType, :status, '趋势测试', now(), now())
                        """)
                .param("id", "RT-" + UUID.randomUUID())
                .param("batchId", batchId)
                .param("itemId", itemId)
                .param("diffType", diffType)
                .param("status", status)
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
        assertEquals(200, response.getStatusCode().value(), "读取对账趋势应成功");
        assertNotNull(response.getBody(), "趋势响应体不能为空");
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
        assertTrue(response.getStatusCode().is2xxSuccessful(), "登录应成功");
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

    private record Session(String cookieHeader, String xsrfToken) {}
}
