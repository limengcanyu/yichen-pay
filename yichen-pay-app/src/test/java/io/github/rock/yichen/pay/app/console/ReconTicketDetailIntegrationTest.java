package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
 * 工单详情与处置时间线（ADR 0075）：一次返回工单本体、原始批次摘要与按正序排列的审计时间线；
 * 商户切片越权与不存在统一 404。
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
class ReconTicketDetailIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String MERCHANT_ID = "MRC-DETAIL";
    private static final String OTHER_MERCHANT_ID = "MRC-DETAIL-OTHER";
    private static final String MERCHANT_USER = "reconDetailUser";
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
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void seed() {
        jdbc.sql("DELETE FROM audit_log").update();
        jdbc.sql("DELETE FROM recon_diff_ticket").update();
        jdbc.sql("DELETE FROM recon_item").update();
        jdbc.sql("DELETE FROM recon_batch").update();
        seedMerchant(MERCHANT_ID, "detail", "详情商户");
        seedMerchant(OTHER_MERCHANT_ID, "detail-other", "详情他商户");
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-DETAIL")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("一次取齐工单本体、批次摘要与正序时间线")
    @SuppressWarnings("unchecked")
    void returnsTicketWithBatchAndOrderedTimeline() {
        String batch = insertBatch(3, 1);
        String ticketId = insertTicket(batch, MERCHANT_ID, "AMOUNT_MISMATCH", 1200L, 1000L, "RESOLVED", 2);
        jdbc.sql("UPDATE recon_diff_ticket SET remark = :remark WHERE id = :id")
                .param("remark", "渠道账单已核对")
                .param("id", ticketId)
                .update();
        // 两条同 target 审计，早的先插入但时间更早，验证时间线是正序而不是审计页的倒序
        insertAudit(ticketId, MERCHANT_ID, "first:渠道账单已核对", Instant.now().minus(1, ChronoUnit.HOURS));
        insertAudit(ticketId, MERCHANT_ID, "second:补录后确认", Instant.now());

        Map<String, Object> body = getJson(
                "/api/console/reconciliation/tickets/" + ticketId,
                login("admin", "admin-pass").cookieHeader());

        Map<String, Object> ticket = (Map<String, Object>) body.get("ticket");
        assertEquals(ticketId, ticket.get("id"));
        assertEquals("AMOUNT_MISMATCH", ticket.get("diffType"));
        assertEquals("RESOLVED", ticket.get("status"));
        assertEquals("渠道账单已核对", ticket.get("remark"));
        assertEquals(1200, num(ticket.get("localAmountMinor")), "两侧金额必须分别返回，不能折叠成一侧");
        assertEquals(1000, num(ticket.get("channelAmountMinor")));

        Map<String, Object> batchView = (Map<String, Object>) body.get("batch");
        assertEquals(batch, batchView.get("id"));
        assertEquals(3, num(batchView.get("totalCount")), "批次摘要是原始行，不按商户重算");
        assertEquals(1, num(batchView.get("diffCount")));
        assertEquals("fake", batchView.get("provider"));

        List<Map<String, Object>> timeline = (List<Map<String, Object>>) body.get("timeline");
        assertEquals(2, timeline.size());
        assertEquals("first:渠道账单已核对", timeline.get(0).get("detail"), "时间线必须正序");
        assertEquals("second:补录后确认", timeline.get(1).get("detail"));
        assertEquals("RECON_TICKET_RESOLVE", timeline.get(0).get("action"));
        assertNotNull(timeline.get(0).get("createdAt"));
    }

    @Test
    @DisplayName("未处理工单时间线是空数组，不是 null")
    @SuppressWarnings("unchecked")
    void openTicketHasEmptyTimeline() {
        String batch = insertBatch(1, 0);
        String ticketId = insertTicket(batch, MERCHANT_ID, "LOCAL_ONLY", 900L, null, "OPEN", 1);

        Map<String, Object> body = getJson(
                "/api/console/reconciliation/tickets/" + ticketId,
                login("admin", "admin-pass").cookieHeader());

        List<Map<String, Object>> timeline = (List<Map<String, Object>>) body.get("timeline");
        assertNotNull(timeline, "空时间线要给 []，null 会让前端多一处空判断");
        assertTrue(timeline.isEmpty());
        assertEquals("OPEN", ((Map<String, Object>) body.get("ticket")).get("status"));
    }

    @Test
    @DisplayName("商户切片：他商户与无主工单对商户 404，平台可读")
    void scopesByMerchantWithUnifiedNotFound() {
        String batch = insertBatch(3, 0);
        String mine = insertTicket(batch, MERCHANT_ID, "LOCAL_ONLY", 1000L, null, "OPEN", 1);
        String others = insertTicket(batch, OTHER_MERCHANT_ID, "LOCAL_ONLY", 2000L, null, "OPEN", 1);
        String orphan = insertTicket(batch, null, "CHANNEL_ONLY", null, 3000L, "OPEN", 1);

        Session merchant = login(MERCHANT_USER, PASSWORD);
        assertEquals(
                200,
                get("/api/console/reconciliation/tickets/" + mine, merchant.cookieHeader())
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                get("/api/console/reconciliation/tickets/" + others, merchant.cookieHeader())
                        .getStatusCode()
                        .value(),
                "越权必须是 404，不能是 403：403 等于承认这个工单号存在");
        assertEquals(
                404,
                get("/api/console/reconciliation/tickets/" + orphan, merchant.cookieHeader())
                        .getStatusCode()
                        .value(),
                "无主工单只对平台可见");

        Session admin = login("admin", "admin-pass");
        assertEquals(
                200,
                get("/api/console/reconciliation/tickets/" + others, admin.cookieHeader())
                        .getStatusCode()
                        .value());
        assertEquals(
                200,
                get("/api/console/reconciliation/tickets/" + orphan, admin.cookieHeader())
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("不存在的工单 404，未登录 401")
    void rejectsMissingAndAnonymous() {
        String batch = insertBatch(1, 0);
        insertTicket(batch, MERCHANT_ID, "LOCAL_ONLY", 1000L, null, "OPEN", 1);
        String cookie = login("admin", "admin-pass").cookieHeader();

        assertEquals(
                404,
                get("/api/console/reconciliation/tickets/RT-NOPE", cookie)
                        .getStatusCode()
                        .value(),
                "不存在的工单与越权同一个 404");
        assertEquals(
                401,
                get("/api/console/reconciliation/tickets/RT-NOPE", null)
                        .getStatusCode()
                        .value(),
                "未登录先被安全链拦成 401，不落到 404");
    }

    private String insertBatch(int total, int diff) {
        LocalDate bizDate = LocalDate.now(ZONE).minusDays(1);
        String id = "RB-" + UUID.randomUUID();
        jdbc.sql(
                        """
                        INSERT INTO recon_batch (id, biz_date, provider, status, total_count, matched_count,
                                                 diff_count, created_at, completed_at)
                        VALUES (:id, :bizDate, 'fake', 'COMPLETED', :total, :matched, :diff, :createdAt, :createdAt)
                        """)
                .param("id", id)
                .param("bizDate", bizDate)
                .param("total", total)
                .param("matched", total - diff)
                .param("diff", diff)
                .param(
                        "createdAt",
                        Timestamp.from(bizDate.atTime(1, 30).atZone(ZONE).toInstant()))
                .update();
        return id;
    }

    /** 返回工单号，供详情端点拼路径。 */
    private String insertTicket(
            String batchId,
            String merchantId,
            String diffType,
            Long localMinor,
            Long channelMinor,
            String status,
            long ageDays) {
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
        String ticketId = "RT-" + UUID.randomUUID();
        jdbc.sql(
                        """
                        INSERT INTO recon_diff_ticket (id, batch_id, recon_item_id, diff_type, status, remark,
                                                       created_at, updated_at)
                        VALUES (:id, :batchId, :itemId, :diffType, :status, NULL, :createdAt, now())
                        """)
                .param("id", ticketId)
                .param("batchId", batchId)
                .param("itemId", itemId)
                .param("diffType", diffType)
                .param("status", status)
                .param("createdAt", Timestamp.from(Instant.now().minus(ageDays, ChronoUnit.DAYS)))
                .update();
        return ticketId;
    }

    private void insertAudit(String ticketId, String merchantId, String detail, Instant createdAt) {
        jdbc.sql(
                        """
                        INSERT INTO audit_log (actor, action, target_type, target_id, merchant_id, detail,
                                               created_at)
                        VALUES ('admin', 'RECON_TICKET_RESOLVE', 'RECON_TICKET', :targetId, :merchantId,
                                :detail, :createdAt)
                        """)
                .param("targetId", ticketId)
                .param("merchantId", merchantId)
                .param("detail", detail)
                .param("createdAt", Timestamp.from(createdAt))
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
