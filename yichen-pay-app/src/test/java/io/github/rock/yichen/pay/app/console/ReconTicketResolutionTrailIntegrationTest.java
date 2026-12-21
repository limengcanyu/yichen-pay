package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 工单处置留痕（ADR 0081）：处理人与处置时间落在工单本体上，列表能按处理人筛，重复处理不改写。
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
class ReconTicketResolutionTrailIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String MERCHANT_ID = "MRC-TRAIL";
    private static final String CONSOLE_RESOLVE = "/api/console/reconciliation/tickets/";
    private static final String TICKET_LIST = "/api/console/reconciliation/tickets";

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

    @BeforeEach
    void clean() {
        jdbc.sql("DELETE FROM audit_log").update();
        jdbc.sql("DELETE FROM recon_diff_ticket").update();
        jdbc.sql("DELETE FROM recon_item").update();
        jdbc.sql("DELETE FROM recon_batch").update();
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, 'trail', '留痕商户', 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", MERCHANT_ID)
                .update();
    }

    @Test
    @DisplayName("控制台处理工单写入处理人与处置时间，响应与列表都能看到")
    void consoleResolveRecordsOperatorAndTime() {
        String batch = insertBatch();
        String ticket = insertTicket(batch, "OPEN");

        Session admin = login();
        ResponseEntity<String> response =
                postJson(CONSOLE_RESOLVE + ticket + "/resolve", admin, "{\"remark\":\"已核对\"}");
        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains("\"resolvedBy\":\"admin\""), response.getBody());
        assertTrue(response.getBody().contains("\"resolvedAt\""));

        assertEquals(
                "admin",
                jdbc.sql("SELECT resolved_by FROM recon_diff_ticket WHERE id = :id")
                        .param("id", ticket)
                        .query(String.class)
                        .single());
        assertNotNull(jdbc.sql("SELECT resolved_at FROM recon_diff_ticket WHERE id = :id")
                .param("id", ticket)
                .query(Timestamp.class)
                .single());

        // 列表两种视角：按 admin 筛得到，按别的处理人筛为空
        ResponseEntity<String> mine = get(TICKET_LIST + "?resolvedBy=admin", admin);
        assertEquals(200, mine.getStatusCode().value());
        assertTrue(mine.getBody().contains(ticket));
        assertTrue(mine.getBody().contains("\"resolvedBy\":\"admin\""));

        ResponseEntity<String> others = get(TICKET_LIST + "?resolvedBy=someone-else", admin);
        assertEquals(200, others.getStatusCode().value());
        assertFalse(others.getBody().contains(ticket), "处理人不匹配时列表应为空");
    }

    @Test
    @DisplayName("重复处理是幂等的：不改备注，也不改写处理人与处置时间")
    void repeatedResolveDoesNotRewriteTrail() {
        String batch = insertBatch();
        String ticket = insertTicket(batch, "OPEN");
        Session admin = login();

        assertEquals(
                200,
                postJson(CONSOLE_RESOLVE + ticket + "/resolve", admin, "{\"remark\":\"第一次\"}")
                        .getStatusCode()
                        .value());
        Instant firstResolvedAt = jdbc.sql("SELECT resolved_at FROM recon_diff_ticket WHERE id = :id")
                .param("id", ticket)
                .query(Timestamp.class)
                .single()
                .toInstant();

        // 把处理人手工改成别的值，模拟「之后又被谁动过」，再确认重复处理不会覆盖回去
        jdbc.sql("UPDATE recon_diff_ticket SET resolved_by = 'someone-else' WHERE id = :id")
                .param("id", ticket)
                .update();

        ResponseEntity<String> again = postJson(CONSOLE_RESOLVE + ticket + "/resolve", admin, "{\"remark\":\"第二次\"}");
        assertEquals(200, again.getStatusCode().value());
        assertTrue(again.getBody().contains("第一次"), "已处理工单的备注不能被覆盖");
        assertEquals(
                "someone-else",
                jdbc.sql("SELECT resolved_by FROM recon_diff_ticket WHERE id = :id")
                        .param("id", ticket)
                        .query(String.class)
                        .single(),
                "OPEN -> RESOLVED 只发生一次，留痕不跟着改写");

        Instant afterResolvedAt = jdbc.sql("SELECT resolved_at FROM recon_diff_ticket WHERE id = :id")
                .param("id", ticket)
                .query(Timestamp.class)
                .single()
                .toInstant();
        assertEquals(firstResolvedAt, afterResolvedAt);
    }

    @Test
    @DisplayName("批量处理把同一个操作人写进每条工单")
    void batchResolveRecordsSameOperator() {
        String batch = insertBatch();
        String a = insertTicket(batch, "OPEN");
        String b = insertTicket(batch, "OPEN");

        ResponseEntity<String> response = postJson(
                TICKET_LIST + "/resolve", login(), "{\"ticketIds\":[\"" + a + "\",\"" + b + "\"],\"remark\":\"批量核对\"}");
        assertEquals(200, response.getStatusCode().value());

        List<String> operators = jdbc.sql("SELECT resolved_by FROM recon_diff_ticket WHERE id IN (:ids) ORDER BY id")
                .param("ids", List.of(a, b))
                .query(String.class)
                .list();
        assertEquals(List.of("admin", "admin"), operators);
        assertEquals(
                2,
                jdbc.sql("SELECT COUNT(*) FROM recon_diff_ticket WHERE resolved_at IS NOT NULL")
                        .query(Long.class)
                        .single(),
                "两条工单都要有处置时间");
    }

    @Test
    @DisplayName("开放 API 没有用户身份，处理人记为 api")
    void openApiResolveRecordsApiOperator() {
        String batch = insertBatch();
        String ticket = insertTicket(batch, "OPEN");

        // 未配置 yichen.security.api-key 时开放 API 不鉴权；路径与 body 见 docs/openapi.yaml
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> response = rest.exchange(
                "/api/reconciliation/tickets/" + ticket + "/resolve",
                HttpMethod.POST,
                new HttpEntity<>("{\"remark\":\"开放 API 处理\"}", headers),
                String.class);
        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains("\"resolvedBy\":\"api\""), response.getBody());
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

    private String insertTicket(String batchId, String status) {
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
                        VALUES (:id, :batchId, :itemId, 'LOCAL_ONLY', :status, NULL, now(), now())
                        """)
                .param("id", id)
                .param("batchId", batchId)
                .param("itemId", itemId)
                .param("status", status)
                .update();
        return id;
    }

    private Session login() {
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
                new HttpEntity<>("{\"username\":\"admin\",\"password\":\"admin-pass\"}", headers),
                String.class);
        collectCookies(response, cookies);
        assertTrue(response.getStatusCode().is2xxSuccessful(), "登录应成功");
        return new Session(cookieHeader(cookies), cookies.get("XSRF-TOKEN"));
    }

    private ResponseEntity<String> postJson(String path, Session session, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        if (session.xsrf() != null) {
            headers.add("X-XSRF-TOKEN", session.xsrf());
        }
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }

    private ResponseEntity<String> get(String path, Session session) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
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
        return null;
    }

    private record Session(String cookieHeader, String xsrf) {}
}
