package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
 * 控制台写入口按登录商户收口（ADR 0205）：归属判定收敛到 {@code ConsoleSupport.requireOwnedApiKey}
 * 之后，越权仍然 404（与不存在不可区分），管理员仍可操作任意商户，未绑定商户的账号统一 403
 * （不再被伪装成「API Key 不存在」）。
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
class ConsoleWriteScopeIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String MERCHANT_A = "MRC-SCOPE-WA";
    private static final String MERCHANT_B = "MRC-SCOPE-WB";
    private static final String PASSWORD = "pass-123";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("商户不能轮换他商户的密钥，越权按不存在处理")
    void merchantCannotRotateOtherMerchantKey() {
        seedMerchant(MERCHANT_A);
        seedMerchant(MERCHANT_B);
        Session admin = login("admin", "admin-pass");
        String keyId = createKey(admin, MERCHANT_B, "他商户密钥");

        Session userA = login(seedUser(MERCHANT_A, "scope-a-rotate"), PASSWORD);
        ResponseEntity<String> denied = post("/api/console/api-keys/" + keyId + "/rotate", userA, "");

        assertEquals(404, denied.getStatusCode().value(), () -> "实际: " + denied.getBody());
        assertTrue(denied.getBody() != null && denied.getBody().contains("API Key 不存在"));
    }

    @Test
    @DisplayName("管理员可以轮换任意商户的密钥（tenantScope 返回 null 即全平台）")
    void adminRotatesAnyMerchantKey() {
        seedMerchant(MERCHANT_A);
        Session admin = login("admin", "admin-pass");
        String keyId = createKey(admin, MERCHANT_A, "管理员轮换源");

        ResponseEntity<String> rotated = post("/api/console/api-keys/" + keyId + "/rotate", admin, "");

        assertEquals(200, rotated.getStatusCode().value(), () -> "实际: " + rotated.getBody());
        assertNotNull(jsonField(rotated.getBody(), "id"));
        assertNotEquals(keyId, jsonField(rotated.getBody(), "id"));
    }

    @Test
    @DisplayName("未绑定商户的账号得到 403，而不是被伪装成密钥不存在")
    void unboundMerchantUserGets403() {
        seedMerchant(MERCHANT_A);
        Session admin = login("admin", "admin-pass");
        String keyId = createKey(admin, MERCHANT_A, "未绑定账号");

        Session unbound = login(seedUnboundUser("scope-unbound"), PASSWORD);
        ResponseEntity<String> response = post("/api/console/api-keys/" + keyId + "/rotate", unbound, "");

        assertEquals(403, response.getStatusCode().value(), () -> "实际: " + response.getBody());
        assertTrue(response.getBody() != null && response.getBody().contains("账号未绑定商户"));
    }

    private String createKey(Session admin, String merchantId, String name) {
        ResponseEntity<String> created =
                post("/api/console/merchants/" + merchantId + "/api-keys", admin, "{\"name\":\"" + name + "\"}");
        assertEquals(201, created.getStatusCode().value(), () -> "签发失败: " + created.getBody());
        String keyId = jsonField(created.getBody(), "id");
        assertNotNull(keyId);
        return keyId;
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

    private ResponseEntity<String> post(String path, Session session, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        headers.setContentType(MediaType.APPLICATION_JSON);
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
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
                .param("name", "写侧收口用例商户 " + id)
                .update();
    }

    private String seedUser(String merchantId, String username) {
        String unique = username + "-" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        """)
                .param("id", "USR-" + UUID.randomUUID())
                .param("merchantId", merchantId)
                .param("username", unique)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
        return unique;
    }

    private String seedUnboundUser(String username) {
        String unique = username + "-" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, NULL, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        """)
                .param("id", "USR-" + UUID.randomUUID())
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
