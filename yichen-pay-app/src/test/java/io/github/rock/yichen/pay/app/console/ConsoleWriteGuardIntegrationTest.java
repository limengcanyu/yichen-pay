package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * 控制台写入口必须自己有一条门禁、兜底只承载读（ADR 0204）。
 *
 * <p>兜底从 {@code authenticated()} 收紧到 {@code denyAll()} 之后，故意打一个「控制器里根本没有该
 * 方法」的写请求，答案从 405（已经通过权限层、进到方法匹配）变成 403（权限层就拒了）。这两条用例
 * 正是这条边界的运行时证据；第三条证明商户自助的写入口没被 denyAll 误伤。</p>
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.security.api-key=platform-test-key",
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.console.admin.username=admin",
            "yichen.console.admin.password=admin-pass"
        })
class ConsoleWriteGuardIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String MERCHANT = "MRC-WRITE-GUARD";
    private static final String PASSWORD = "pass-123";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("没有声明的写方法在权限层就被拒（403 而不是 405）")
    void undeclaredWriteMethodIsForbidden() {
        Session admin = login("admin", "admin-pass");

        // 只有 GET /api/console/overview，PATCH 没有任何 matcher：兜底是 denyAll，权限层先拒
        ResponseEntity<String> patched = exchange(HttpMethod.PATCH, "/api/console/overview", admin, "{}");
        assertEquals(403, patched.getStatusCode().value(), () -> "实际: " + patched.getStatusCode());
        assertTrue(patched.getBody() != null && patched.getBody().contains("无权访问"));

        // DELETE 同理：能到方法匹配层就会是 405，403 说明停在授权层
        ResponseEntity<String> deleted = exchange(HttpMethod.DELETE, "/api/console/overview", admin, null);
        assertEquals(403, deleted.getStatusCode().value(), () -> "实际: " + deleted.getStatusCode());
    }

    @Test
    @DisplayName("读接口仍然是登录即可（GET 没有被 denyAll 误伤）")
    void readsStillOpenToAnyLoggedInUser() {
        seedMerchant(MERCHANT);
        Session merchant = login(seedUser("wg-read-user"), PASSWORD);

        assertEquals(
                200,
                exchange(HttpMethod.GET, "/api/console/overview", merchant, null)
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("商户仍可建本商户套餐：显式门禁没把商户自助的写入口弄成 403")
    void merchantStillWritesOwnPlan() {
        seedMerchant(MERCHANT);
        Session merchant = login(seedUser("wg-plan-user"), PASSWORD);
        String code = "WG-" + UUID.randomUUID();

        ResponseEntity<String> created = exchange(
                HttpMethod.POST,
                "/api/console/plans",
                merchant,
                "{\"code\":\"" + code + "\",\"name\":\"门禁用例套餐\",\"amountMinor\":9900,"
                        + "\"currency\":\"CNY\",\"periodDays\":30,\"trialDays\":14}");

        assertEquals(201, created.getStatusCode().value(), () -> "实际: " + created.getBody());
        assertTrue(created.getBody() != null && created.getBody().contains(MERCHANT));
    }

    private ResponseEntity<String> exchange(HttpMethod method, String path, Session session, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        return rest.exchange(path, method, new HttpEntity<>(body, headers), String.class);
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
        assertEquals(200, response.getStatusCode().value(), () -> "登录失败: " + response.getBody());
        collectCookies(response, cookies);
        return new Session(cookieHeader(cookies), cookies.getOrDefault("XSRF-TOKEN", token));
    }

    private void seedMerchant(String id) {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO NOTHING
                        """)
                .param("id", id)
                .param("code", id.toLowerCase())
                .param("name", "写入口门禁用例商户 " + id)
                .update();
    }

    private String seedUser(String username) {
        String unique = username + "-" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        """)
                .param("id", "USR-" + UUID.randomUUID())
                .param("merchantId", MERCHANT)
                .param("username", unique)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
        return unique;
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
        int at = body.indexOf(needle);
        if (at < 0) {
            return null;
        }
        int start = at + needle.length();
        if (start >= body.length() || body.charAt(start) != '"') {
            return null;
        }
        int end = body.indexOf('"', start + 1);
        return end < 0 ? null : body.substring(start + 1, end);
    }

    private record Session(String cookieHeader, String csrfToken) {}
}
