package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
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
 * 差异工单批量处理（ADR 0073）：逐条独立、部分成功、三段返回、逐条审计，以及权限缺口回归。
 *
 * <p>权限用例是本类的重点：{@code tickets/&#42;/resolve} 是精确路径，批量端点若不显式声明
 * {@code PLATFORM_ADMIN} 会落到 {@code authenticated()}，商户用户就能关掉任意工单。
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
class ReconTicketBatchResolveIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String MERCHANT_ID = "MRC-BATCH";
    private static final String MERCHANT_USER = "reconBatchUser";
    private static final String PASSWORD = "pass-123";
    private static final String RESOLVE_ENDPOINT = "/api/console/reconciliation/tickets/resolve";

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
        seedMerchant(MERCHANT_ID, "batch", "批量商户");
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-BATCH")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("部分成功：处理 OPEN、跳过已处理、报出不存在，三段各自准确且备注落库")
    @SuppressWarnings("unchecked")
    void resolvesPartially() {
        String batch = insertBatch();
        String openA = insertTicket(batch, "OPEN", null);
        String openB = insertTicket(batch, "OPEN", null);
        String already = insertTicket(batch, "RESOLVED", "之前已核");
        String missing = "RT-NOT-EXIST";

        Session admin = login("admin", "admin-pass");
        ResponseEntity<Map> response = postJson(
                RESOLVE_ENDPOINT,
                admin,
                "{\"ticketIds\":[\"" + openA + "\",\"" + openB + "\",\"" + already + "\",\"" + missing + "\"],"
                        + "\"remark\":\"  渠道账单已核对，本地补单  \"}");
        assertEquals(200, response.getStatusCode().value());
        Map<String, Object> body = response.getBody();
        assertNotNull(body);
        assertEquals(List.of(openA, openB), body.get("resolved"), "两张 OPEN 都要处理掉");
        assertEquals(List.of(already), body.get("skipped"), "已处理是幂等跳过，不是失败");
        assertEquals(List.of(missing), body.get("missing"));

        assertEquals(
                "RESOLVED",
                jdbc.sql("SELECT status FROM recon_diff_ticket WHERE id = :id")
                        .param("id", openB)
                        .query(String.class)
                        .single());
        assertEquals(
                "渠道账单已核对，本地补单",
                jdbc.sql("SELECT remark FROM recon_diff_ticket WHERE id = :id")
                        .param("id", openB)
                        .query(String.class)
                        .single(),
                "备注要 trim 后落库");
        assertEquals(
                "之前已核",
                jdbc.sql("SELECT remark FROM recon_diff_ticket WHERE id = :id")
                        .param("id", already)
                        .query(String.class)
                        .single(),
                "已处理的工单不能被新备注覆盖");

        List<String> auditTargets = jdbc.sql(
                        "SELECT target_id FROM audit_log WHERE action = 'RECON_TICKET_RESOLVE' ORDER BY target_id")
                .query(String.class)
                .list();
        assertEquals(
                List.of(openA, openB).stream().sorted().toList(),
                auditTargets,
                "只给真正处理的工单留审计；skipped / missing 没有状态变更");
        String detail = jdbc.sql(
                        "SELECT detail FROM audit_log WHERE action = 'RECON_TICKET_RESOLVE' AND target_id = :id")
                .param("id", openA)
                .query(String.class)
                .single();
        assertTrue(detail.startsWith("batch:"), "批量处理的审计 detail 要能区分来源");
    }

    @Test
    @DisplayName("重复 id 去重，同一张工单只处理一次也只留一条审计")
    @SuppressWarnings("unchecked")
    void deduplicatesTicketIds() {
        String batch = insertBatch();
        String ticket = insertTicket(batch, "OPEN", null);

        ResponseEntity<Map> response = postJson(
                RESOLVE_ENDPOINT,
                login("admin", "admin-pass"),
                "{\"ticketIds\":[\"" + ticket + "\",\" " + ticket + " \",\"" + ticket + "\"],"
                        + "\"remark\":\"重复勾选\"}");
        assertEquals(200, response.getStatusCode().value());
        assertEquals(List.of(ticket), response.getBody().get("resolved"));
        assertEquals(
                1,
                jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'RECON_TICKET_RESOLVE'")
                        .query(Long.class)
                        .single(),
                "去重后只能有一条审计");
    }

    @Test
    @DisplayName("权限回归：商户用户批量处理返回 403，工单保持 OPEN")
    void rejectsMerchantUser() {
        String batch = insertBatch();
        String ticket = insertTicket(batch, "OPEN", null);

        ResponseEntity<String> response = postJsonString(
                RESOLVE_ENDPOINT,
                login(MERCHANT_USER, PASSWORD),
                "{\"ticketIds\":[\"" + ticket + "\"],\"remark\":\"商户自助关单\"}");
        assertEquals(403, response.getStatusCode().value(), "批量处理只能平台管理员做");
        assertEquals(
                "OPEN",
                jdbc.sql("SELECT status FROM recon_diff_ticket WHERE id = :id")
                        .param("id", ticket)
                        .query(String.class)
                        .single(),
                "被拒绝的请求不能改动工单状态");
    }

    @Test
    @DisplayName("参数校验：空列表、空备注、超上限都返回 400")
    void validatesRequest() {
        String batch = insertBatch();
        String ticket = insertTicket(batch, "OPEN", null);
        Session admin = login("admin", "admin-pass");

        assertEquals(
                400,
                postJsonString(RESOLVE_ENDPOINT, admin, "{\"ticketIds\":[],\"remark\":\"x\"}")
                        .getStatusCode()
                        .value(),
                "空列表要拒绝");
        assertEquals(
                400,
                postJsonString(RESOLVE_ENDPOINT, admin, "{\"remark\":\"x\"}")
                        .getStatusCode()
                        .value(),
                "缺 ticketIds 要拒绝");
        assertEquals(
                400,
                postJsonString(RESOLVE_ENDPOINT, admin, "{\"ticketIds\":[\"" + ticket + "\"],\"remark\":\"   \"}")
                        .getStatusCode()
                        .value(),
                "批量必须留备注，纯空白等于没填");

        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 201; i++) {
            ids.add("RT-" + i);
        }
        String tooMany = "{\"ticketIds\":["
                + String.join(",", ids.stream().map(id -> "\"" + id + "\"").toList()) + "],\"remark\":\"一次太多\"}";
        assertEquals(
                400,
                postJsonString(RESOLVE_ENDPOINT, admin, tooMany).getStatusCode().value(),
                "超过 200 张要拒绝");
        assertEquals(
                "OPEN",
                jdbc.sql("SELECT status FROM recon_diff_ticket WHERE id = :id")
                        .param("id", ticket)
                        .query(String.class)
                        .single());
    }

    @Test
    @DisplayName("未登录批量处理返回 401（先取 CSRF，否则会被 CSRF 拦成 403）")
    void rejectsAnonymous() {
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        ResponseEntity<String> response = rest.exchange(
                RESOLVE_ENDPOINT,
                HttpMethod.POST,
                jsonEntity(cookieHeader(cookies), jsonField(csrf.getBody(), "token"), "{}"),
                String.class);
        assertEquals(401, response.getStatusCode().value());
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

    private String insertTicket(String batchId, String status, String remark) {
        long itemId = jdbc.sql(
                        """
                        INSERT INTO recon_item (batch_id, kind, biz_no, local_amount_minor,
                                                channel_amount_minor, local_status, channel_status, currency,
                                                diff_type, created_at, merchant_id)
                        VALUES (:batchId, 'PAYMENT', :bizNo, 1000, NULL, 'SUCCEEDED', NULL,
                                'CNY', 'LOCAL_ONLY', now(), :merchantId)
                        RETURNING id
                        """)
                .param("batchId", batchId)
                .param("bizNo", "BIZ-" + UUID.randomUUID())
                .param("merchantId", MERCHANT_ID)
                .query(Long.class)
                .single();
        String id = "RT-" + UUID.randomUUID();
        jdbc.sql(
                        """
                        INSERT INTO recon_diff_ticket (id, batch_id, recon_item_id, diff_type, status, remark,
                                                       created_at, updated_at)
                        VALUES (:id, :batchId, :itemId, 'LOCAL_ONLY', :status, :remark, now(), now())
                        """)
                .param("id", id)
                .param("batchId", batchId)
                .param("itemId", itemId)
                .param("status", status)
                .param("remark", remark)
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
    private ResponseEntity<Map> postJson(String path, Session session, String body) {
        ResponseEntity<Map> response = rest.exchange(
                path, HttpMethod.POST, jsonEntity(session.cookieHeader(), session.xsrf(), body), Map.class);
        return response;
    }

    private ResponseEntity<String> postJsonString(String path, Session session, String body) {
        return rest.exchange(
                path, HttpMethod.POST, jsonEntity(session.cookieHeader(), session.xsrf(), body), String.class);
    }

    private static HttpEntity<String> jsonEntity(String cookie, String xsrf, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (cookie != null && !cookie.isBlank()) {
            headers.add(HttpHeaders.COOKIE, cookie);
        }
        if (xsrf != null && !xsrf.isBlank()) {
            headers.add("X-XSRF-TOKEN", xsrf);
        }
        return new HttpEntity<>(body, headers);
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
        return new Session(cookieHeader(cookies), cookies.get("XSRF-TOKEN"));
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

    private record Session(String cookieHeader, String xsrf) {}
}
