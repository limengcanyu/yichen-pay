package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.security.ApiKeyHasher;
import java.time.Instant;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 控制台套餐管理（ADR 0044）：登录商户自助创建与归档、管理员指定归属、
 * 编码在本商户内唯一、归档后不能建新订阅、越权 404，创建与归档写审计。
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
@Testcontainers
class ConsolePlanIntegrationTest {

    private static final String MERCHANT_A = "MRC-PLAN-CTA";
    private static final String MERCHANT_B = "MRC-PLAN-CTB";
    private static final String PASSWORD = "pass-123";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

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

    @Autowired
    private MerchantApiKeyRepository apiKeys;

    @Test
    @DisplayName("商户用户创建套餐落在本商户，并写创建审计")
    void merchantCreatesOwnPlan() {
        seedMerchant(MERCHANT_A);
        Session session = loginAs(seedUser(MERCHANT_A, "plan-a-user"));

        ResponseEntity<String> response =
                post("/api/console/plans", session, planBody("CTL-" + UUID.randomUUID(), 9900, 30, 14));

        assertEquals(201, response.getStatusCode().value());
        assertEquals(MERCHANT_A, jsonField(response.getBody(), "merchantId"));
        String planId = jsonField(response.getBody(), "id");
        assertNotNull(planId);

        long audits = jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'PLAN_CREATE' AND target_id = :id")
                .param("id", planId)
                .query(Long.class)
                .single();
        assertEquals(1, audits);
    }

    @Test
    @DisplayName("管理员创建可指定归属商户，不指定则落默认商户")
    void adminChoosesMerchant() {
        seedMerchant(MERCHANT_B);
        Session admin = login("admin", "admin-pass");

        ResponseEntity<String> targeted =
                post("/api/console/plans", admin, planBodyWithMerchant("ADM-" + UUID.randomUUID(), 19900, MERCHANT_B));
        assertEquals(201, targeted.getStatusCode().value());
        assertEquals(MERCHANT_B, jsonField(targeted.getBody(), "merchantId"));

        ResponseEntity<String> fallback =
                post("/api/console/plans", admin, planBody("DEF-" + UUID.randomUUID(), 9900, 30, 14));
        assertEquals(201, fallback.getStatusCode().value());
        assertEquals("MRC-DEFAULT", jsonField(fallback.getBody(), "merchantId"));
    }

    @Test
    @DisplayName("同一商户内编码重复返回 409")
    void rejectsDuplicateCode() {
        seedMerchant(MERCHANT_A);
        Session session = loginAs(seedUser(MERCHANT_A, "plan-dup-user"));
        String code = "DUP-" + UUID.randomUUID();

        assertEquals(
                201,
                post("/api/console/plans", session, planBody(code, 9900, 30, 14))
                        .getStatusCode()
                        .value());
        assertEquals(
                409,
                post("/api/console/plans", session, planBody(code, 19900, 30, 14))
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("归档后套餐不能再建新订阅，二次归档返回 400，并写归档审计")
    void archivesPlan() {
        seedMerchant(MERCHANT_A);
        Session session = loginAs(seedUser(MERCHANT_A, "plan-arch-user"));
        String code = "ARCH-" + UUID.randomUUID();
        String planId = jsonField(
                post("/api/console/plans", session, planBody(code, 9900, 30, 14))
                        .getBody(),
                "id");

        ResponseEntity<String> archived = post("/api/console/plans/" + planId + "/archive", session, null);
        assertEquals(200, archived.getStatusCode().value());
        assertEquals("ARCHIVED", jsonField(archived.getBody(), "status"));

        // 平台全局密钥按默认商户解析套餐，这里要用套餐所属商户的密钥才能命中
        assertEquals(
                409,
                openApiPost(
                                "/api/subscriptions/from-plan",
                                "{\"customerId\":\"C-X\",\"planCode\":\"" + code + "\"}",
                                issueKey(MERCHANT_A))
                        .getStatusCode()
                        .value());
        assertEquals(
                400,
                post("/api/console/plans/" + planId + "/archive", session, null)
                        .getStatusCode()
                        .value());

        long audits = jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'PLAN_ARCHIVE' AND target_id = :id")
                .param("id", planId)
                .query(Long.class)
                .single();
        assertEquals(1, audits);
    }

    @Test
    @DisplayName("商户用户只能看到本商户套餐，归档他商户套餐按不存在处理")
    void merchantScopedToOwnPlans() {
        seedMerchant(MERCHANT_A);
        seedMerchant(MERCHANT_B);
        Session sessionA = loginAs(seedUser(MERCHANT_A, "plan-scope-a"));
        Session sessionB = loginAs(seedUser(MERCHANT_B, "plan-scope-b"));

        String ownPlanId = jsonField(
                post("/api/console/plans", sessionA, planBody("OWN-" + UUID.randomUUID(), 9900, 30, 14))
                        .getBody(),
                "id");
        String otherPlanId = jsonField(
                post("/api/console/plans", sessionB, planBody("OTHER-" + UUID.randomUUID(), 9900, 30, 14))
                        .getBody(),
                "id");

        ResponseEntity<String> list = get("/api/console/plans?size=200", sessionA);
        assertEquals(200, list.getStatusCode().value());
        assertTrue(list.getBody().contains(ownPlanId));
        assertFalse(list.getBody().contains(otherPlanId));

        assertEquals(
                404,
                post("/api/console/plans/" + otherPlanId + "/archive", sessionA, null)
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("列表按状态过滤，归档的套餐出现在 ARCHIVED 里")
    void listFiltersByStatus() {
        seedMerchant(MERCHANT_A);
        Session session = loginAs(seedUser(MERCHANT_A, "plan-filter-user"));
        String planId = jsonField(
                post("/api/console/plans", session, planBody("FLT-" + UUID.randomUUID(), 9900, 30, 14))
                        .getBody(),
                "id");
        assertEquals(
                200,
                post("/api/console/plans/" + planId + "/archive", session, null)
                        .getStatusCode()
                        .value());

        ResponseEntity<String> archivedList = get("/api/console/plans?status=ARCHIVED&size=200", session);
        assertEquals(200, archivedList.getStatusCode().value());
        assertTrue(archivedList.getBody().contains(planId));
        assertTrue(Long.parseLong(jsonField(archivedList.getBody(), "total")) >= 1);
    }

    private static String planBody(String code, long amountMinor, int periodDays, int trialDays) {
        return "{\"code\":\"" + code + "\",\"name\":\"套餐 " + code + "\",\"amountMinor\":" + amountMinor
                + ",\"currency\":\"CNY\",\"periodDays\":" + periodDays + ",\"trialDays\":" + trialDays + "}";
    }

    private static String planBodyWithMerchant(String code, long amountMinor, String merchantId) {
        return "{\"code\":\"" + code + "\",\"name\":\"套餐 " + code + "\",\"amountMinor\":" + amountMinor
                + ",\"currency\":\"CNY\",\"periodDays\":30,\"trialDays\":14,\"merchantId\":\"" + merchantId + "\"}";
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
                .param("name", "控制台套餐商户 " + id)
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

    private Session loginAs(String merchantUsername) {
        return login(merchantUsername, PASSWORD);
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

    private ResponseEntity<String> get(String path, Session session) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    private ResponseEntity<String> post(String path, Session session, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }

    private String issueKey(String merchantId) {
        String plaintext = ApiKeyHasher.generate();
        apiKeys.insert(
                "KEY-" + UUID.randomUUID().toString().replace("-", ""),
                merchantId,
                "控制台套餐测试密钥",
                ApiKeyHasher.prefix(plaintext),
                ApiKeyHasher.sha256Hex(plaintext),
                Instant.now(),
                null);
        return plaintext;
    }

    private ResponseEntity<String> openApiPost(String path, String body, String apiKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-API-Key", apiKey);
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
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
        char first = body.charAt(start);
        if (first == '"') {
            int end = body.indexOf('"', start + 1);
            return body.substring(start + 1, end);
        }
        int end = start;
        while (end < body.length() && ",}".indexOf(body.charAt(end)) < 0) {
            end++;
        }
        return body.substring(start, end).trim();
    }

    private record Session(String cookieHeader, String csrfToken) {}
}
