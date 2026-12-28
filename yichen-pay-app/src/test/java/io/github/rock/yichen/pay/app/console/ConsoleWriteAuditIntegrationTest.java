package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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

/**
 * 控制台每个写入口都留痕（ADR 0195）：建商户、建用户、登录、登出四条曾经完全不写审计的入口，
 * 必须各写一条能被审计页查到的记录；建用户的 detail 不许带密码。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.console.admin.username=admin",
            "yichen.console.admin.password=admin-pass",
            "yichen.webhook.enabled=false",
            "yichen.webhook.alert-interval-ms=3600000",
            "yichen.webhook.alert-initial-delay-ms=3600000",
            "yichen.refund.recovery-initial-delay-ms=3600000"
        })
class ConsoleWriteAuditIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String MERCHANT = "MRC-WRITEAUDIT";
    private static final String USERNAME = "writeaudit-user";
    private static final String PASSWORD = "writeaudit-pass";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void seed() {
        jdbc.sql("DELETE FROM audit_log").update();
        jdbc.sql("DELETE FROM app_user WHERE username = :username")
                .param("username", USERNAME)
                .update();
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, 'writeaudit', '写入口审计商户', 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", MERCHANT)
                .update();
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES ('USR-WRITEAUDIT', :merchantId, :username, :passwordHash, 'MERCHANT_USER', true,
                                now(), now())
                        """)
                .param("merchantId", MERCHANT)
                .param("username", USERNAME)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("新建商户写一条 MERCHANT_CREATE，资源就是新商户自己")
    void createMerchantIsAudited() {
        Map<String, String> cookies = new HashMap<>();
        loginAsAdmin(cookies);

        String code = "w" + UUID.randomUUID().toString().substring(0, 8);
        ResponseEntity<String> response = post(
                "/api/console/merchants",
                "{\"code\":\"" + code + "\",\"name\":\"审计新商户\"}",
                refreshCsrf(cookies),
                cookies);

        assertEquals(201, response.getStatusCode().value());
        String merchantId = jsonField(response.getBody(), "id");
        Map<String, Object> row = onlyRow("MERCHANT_CREATE", merchantId);
        assertEquals("admin", row.get("actor"));
        assertEquals("MERCHANT", row.get("target_type"));
        assertEquals(merchantId, row.get("merchant_id"), "商户建档的审计应挂在商户自己名下");
        assertTrue(String.valueOf(row.get("detail")).contains("code=" + code));
    }

    @Test
    @DisplayName("新建用户写一条 CONSOLE_USER_CREATE，detail 不含明文密码")
    void createUserIsAuditedWithoutPassword() {
        Map<String, String> cookies = new HashMap<>();
        loginAsAdmin(cookies);

        String username = "audit-new-" + UUID.randomUUID().toString().substring(0, 8);
        String body = "{\"merchantId\":\"" + MERCHANT + "\",\"username\":\"" + username
                + "\",\"password\":\"secret-should-not-leak\"}";
        ResponseEntity<String> response = post("/api/console/users", body, refreshCsrf(cookies), cookies);

        assertEquals(201, response.getStatusCode().value());
        String userId = jsonField(response.getBody(), "id");
        Map<String, Object> row = onlyRow("CONSOLE_USER_CREATE", userId);
        assertEquals("CONSOLE_USER", row.get("target_type"));
        assertEquals(MERCHANT, row.get("merchant_id"));
        String detail = String.valueOf(row.get("detail"));
        assertTrue(detail.contains("username=" + username));
        assertFalse(detail.contains("secret-should-not-leak"), "审计 detail 不许出现明文密码");

        jdbc.sql("DELETE FROM app_user WHERE id = :id").param("id", userId).update();
    }

    @Test
    @DisplayName("登录成功写一条 CONSOLE_LOGIN，actor 是登录者本人")
    void loginIsAudited() {
        Map<String, String> cookies = new HashMap<>();
        ResponseEntity<String> response = login(USERNAME, PASSWORD, refreshCsrf(cookies), cookies);

        assertEquals(200, response.getStatusCode().value());
        Map<String, Object> row = onlyRow("CONSOLE_LOGIN", "USR-WRITEAUDIT");
        assertEquals(USERNAME, row.get("actor"));
        assertEquals("CONSOLE_USER", row.get("target_type"));
        assertEquals(MERCHANT, row.get("merchant_id"));
        assertTrue(String.valueOf(row.get("detail")).startsWith("ip="));
    }

    @Test
    @DisplayName("主动登出写一条 CONSOLE_LOGOUT，与自然过期区分开")
    void logoutIsAudited() {
        Map<String, String> cookies = new HashMap<>();
        login(USERNAME, PASSWORD, refreshCsrf(cookies), cookies);

        ResponseEntity<String> response = post("/api/console/auth/logout", "{}", refreshCsrf(cookies), cookies);

        assertEquals(204, response.getStatusCode().value());
        Map<String, Object> row = onlyRow("CONSOLE_LOGOUT", "USR-WRITEAUDIT");
        assertEquals(USERNAME, row.get("actor"));
        assertEquals(MERCHANT, row.get("merchant_id"));
    }

    @Test
    @DisplayName("没有会话的登出被拒，也不留一条没有 actor 的审计")
    void logoutWithoutSessionIsRejectedAndNotAudited() {
        Map<String, String> cookies = new HashMap<>();
        String csrf = refreshCsrf(cookies);

        ResponseEntity<String> response = post("/api/console/auth/logout", "{}", csrf, cookies);

        assertNotEquals(204, response.getStatusCode().value());
        assertEquals(0, countAudits("CONSOLE_LOGOUT", "USR-WRITEAUDIT"));
    }

    // ------------------------------------------------------------------ 辅助

    private void loginAsAdmin(Map<String, String> cookies) {
        ResponseEntity<String> response = login("admin", "admin-pass", refreshCsrf(cookies), cookies);
        assertEquals(200, response.getStatusCode().value());
        jdbc.sql("DELETE FROM audit_log").update();
    }

    private String refreshCsrf(Map<String, String> cookies) {
        HttpHeaders headers = new HttpHeaders();
        if (!cookies.isEmpty()) {
            headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        }
        ResponseEntity<String> response =
                rest.exchange("/api/console/auth/csrf", HttpMethod.GET, new HttpEntity<>(headers), String.class);
        collectCookies(response, cookies);
        return jsonField(response.getBody(), "token");
    }

    private ResponseEntity<String> login(String username, String password, String csrf, Map<String, String> cookies) {
        return post(
                "/api/console/auth/login",
                "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}",
                csrf,
                cookies);
    }

    private ResponseEntity<String> post(String path, String body, String csrf, Map<String, String> cookies) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", csrf);
        if (!cookies.isEmpty()) {
            headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        }
        ResponseEntity<String> response = rest.postForEntity(path, new HttpEntity<>(body, headers), String.class);
        collectCookies(response, cookies);
        return response;
    }

    private Map<String, Object> onlyRow(String action, String targetId) {
        List<Map<String, Object>> rows = jdbc.sql(
                        """
                        SELECT actor, action, target_type, target_id, merchant_id, detail
                        FROM audit_log WHERE action = :action AND target_id = :targetId
                        """)
                .param("action", action)
                .param("targetId", targetId)
                .query()
                .listOfRows();
        assertEquals(1, rows.size(), action + " 应恰好一条审计：" + rows);
        return rows.getFirst();
    }

    private int countAudits(String action, String targetId) {
        return jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = :action AND target_id = :targetId")
                .param("action", action)
                .param("targetId", targetId)
                .query(Integer.class)
                .single();
    }

    private static void collectCookies(ResponseEntity<String> response, Map<String, String> cookies) {
        List<String> setCookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        if (setCookies == null) {
            return;
        }
        for (String setCookie : setCookies) {
            String[] parts = setCookie.split(";");
            int eq = parts[0].indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = parts[0].substring(0, eq);
            String value = parts[0].substring(eq + 1);
            if (value.isEmpty()) {
                cookies.remove(name);
            } else {
                cookies.put(name, value);
            }
        }
    }

    private static String cookieHeader(Map<String, String> cookies) {
        return cookies.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .reduce((left, right) -> left + "; " + right)
                .orElse("");
    }

    private static String jsonField(String body, String field) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(field) + "\"\\s*:\\s*\"([^\"]*)\"")
                .matcher(body);
        assertTrue(matcher.find(), "响应中缺少字段: " + field);
        return matcher.group(1);
    }
}
