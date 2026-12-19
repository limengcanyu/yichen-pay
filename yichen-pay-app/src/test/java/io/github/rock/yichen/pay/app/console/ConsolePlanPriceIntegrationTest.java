package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * 控制台价目历史与改价（ADR 0046）：改价退役旧版本、写审计、越权 404、
 * 归档后改价与同价/币种变更 409、未登录 401。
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
class ConsolePlanPriceIntegrationTest {

    private static final String MERCHANT_A = "MRC-PRICE-CTA";
    private static final String MERCHANT_B = "MRC-PRICE-CTB";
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

    @Test
    @DisplayName("商户用户改本商户套餐：返回新版本，旧版本退役，并写改价审计")
    void merchantRepricesOwnPlan() {
        seedMerchant(MERCHANT_A);
        Session session = loginAs(seedUser(MERCHANT_A, "price-a-user"));
        String planId = jsonField(
                post("/api/console/plans", session, planBody("CTA-" + UUID.randomUUID(), 9900))
                        .getBody(),
                "id");
        assertNotNull(planId);

        ResponseEntity<String> repriced = post("/api/console/plans/" + planId + "/prices", session, priceBody(19900));
        assertEquals(201, repriced.getStatusCode().value());
        assertEquals("19900", jsonField(repriced.getBody(), "amountMinor"));
        assertEquals("2", jsonField(repriced.getBody(), "priceVersion"));
        assertEquals("ACTIVE", jsonField(repriced.getBody(), "status"));

        ResponseEntity<String> history = get("/api/console/plans/" + planId + "/prices", session);
        assertEquals(200, history.getStatusCode().value());
        // 版本倒序：v2 在售、v1 退役
        assertTrue(history.getBody().contains("\"versionNo\":2"));
        assertTrue(history.getBody().contains("\"versionNo\":1"));
        assertTrue(history.getBody().contains("RETIRED"));

        long audits = jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'PLAN_REPRICE' AND target_id = :id")
                .param("id", planId)
                .query(Long.class)
                .single();
        assertEquals(1, audits);
    }

    @Test
    @DisplayName("商户用户改不了别家套餐的价，也看不到别家价目历史")
    void merchantScopedToOwnPlanPrices() {
        seedMerchant(MERCHANT_A);
        seedMerchant(MERCHANT_B);
        Session sessionA = loginAs(seedUser(MERCHANT_A, "price-scope-a"));
        Session sessionB = loginAs(seedUser(MERCHANT_B, "price-scope-b"));
        String planId = jsonField(
                post("/api/console/plans", sessionA, planBody("OWN-" + UUID.randomUUID(), 9900))
                        .getBody(),
                "id");

        assertEquals(
                404,
                post("/api/console/plans/" + planId + "/prices", sessionB, priceBody(19900))
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                get("/api/console/plans/" + planId + "/prices", sessionB)
                        .getStatusCode()
                        .value());

        ResponseEntity<String> history = get("/api/console/plans/" + planId + "/prices", sessionA);
        assertEquals(200, history.getStatusCode().value());
        assertFalse(history.getBody().contains("\"versionNo\":2"));
    }

    @Test
    @DisplayName("已归档套餐、同价与币种变更都拒绝改价")
    void rejectsInvalidReprice() {
        seedMerchant(MERCHANT_A);
        Session session = loginAs(seedUser(MERCHANT_A, "price-bad-user"));
        String planId = jsonField(
                post("/api/console/plans", session, planBody("BAD-" + UUID.randomUUID(), 9900))
                        .getBody(),
                "id");

        assertEquals(
                409,
                post("/api/console/plans/" + planId + "/prices", session, priceBody(9900))
                        .getStatusCode()
                        .value());
        assertEquals(
                409,
                post(
                                "/api/console/plans/" + planId + "/prices",
                                session,
                                "{\"amountMinor\":19900,\"currency\":\"USD\"}")
                        .getStatusCode()
                        .value());
        assertEquals(
                200,
                post("/api/console/plans/" + planId + "/archive", session, null)
                        .getStatusCode()
                        .value());
        assertEquals(
                409,
                post("/api/console/plans/" + planId + "/prices", session, priceBody(19900))
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("控制台迁移存量订阅返回本批结果并写迁移审计")
    void consoleMigratesAndAudits() {
        seedMerchant(MERCHANT_A);
        Session session = loginAs(seedUser(MERCHANT_A, "price-migrate-user"));
        String planId = jsonField(
                post("/api/console/plans", session, planBody("MIG-" + UUID.randomUUID(), 9900))
                        .getBody(),
                "id");
        assertEquals(
                201,
                post("/api/console/plans/" + planId + "/prices", session, priceBody(19900))
                        .getStatusCode()
                        .value());
        String v1 = jdbc.sql("SELECT id FROM plan_price WHERE plan_id = :id AND version_no = 1")
                .param("id", planId)
                .query(String.class)
                .single();
        String v2 = jdbc.sql("SELECT id FROM plan_price WHERE plan_id = :id AND version_no = 2")
                .param("id", planId)
                .query(String.class)
                .single();

        ResponseEntity<String> migrated = post(
                "/api/console/plans/" + planId + "/price-migrations",
                session,
                "{\"fromPriceId\":\"" + v1 + "\",\"toPriceId\":\"" + v2 + "\"}");
        // 本类只建套餐不建订阅，因此本批迁移 0 条，但端点、批次与审计都要成立
        assertEquals(200, migrated.getStatusCode().value());
        assertEquals("1", jsonField(migrated.getBody(), "fromVersion"));
        assertEquals("2", jsonField(migrated.getBody(), "toVersion"));
        assertEquals("0", jsonField(migrated.getBody(), "remaining"));

        long audits = jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'PLAN_PRICE_MIGRATE' AND target_id = :id")
                .param("id", planId)
                .query(Long.class)
                .single();
        assertEquals(1, audits);

        // 来源仍是在售价时拒绝
        assertEquals(
                409,
                post(
                                "/api/console/plans/" + planId + "/price-migrations",
                                session,
                                "{\"fromPriceId\":\"" + v2 + "\",\"toPriceId\":\"" + v2 + "\"}")
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("迁移批次历史按创建时间倒序返回，越权 404、未登录 401")
    void listsMigrationBatches() {
        seedMerchant(MERCHANT_A);
        seedMerchant(MERCHANT_B);
        Session session = loginAs(seedUser(MERCHANT_A, "price-history-user"));
        String planId = jsonField(
                post("/api/console/plans", session, planBody("HIS-" + UUID.randomUUID(), 9900))
                        .getBody(),
                "id");
        String emptyBody = get("/api/console/plans/" + planId + "/price-migrations", session)
                .getBody();
        assertEquals("[]", emptyBody);

        assertEquals(
                201,
                post("/api/console/plans/" + planId + "/prices", session, priceBody(19900))
                        .getStatusCode()
                        .value());
        String v1 = jdbc.sql("SELECT id FROM plan_price WHERE plan_id = :id AND version_no = 1")
                .param("id", planId)
                .query(String.class)
                .single();
        String v2 = jdbc.sql("SELECT id FROM plan_price WHERE plan_id = :id AND version_no = 2")
                .param("id", planId)
                .query(String.class)
                .single();
        post(
                "/api/console/plans/" + planId + "/price-migrations",
                session,
                "{\"fromPriceId\":\"" + v1 + "\",\"toPriceId\":\"" + v2 + "\"}");

        ResponseEntity<String> history = get("/api/console/plans/" + planId + "/price-migrations", session);
        assertEquals(200, history.getStatusCode().value());
        assertTrue(history.getBody().contains("\"fromVersion\":1"));
        assertTrue(history.getBody().contains("\"toVersion\":2"));
        assertTrue(history.getBody().contains("\"migratedCount\":0"));
        assertTrue(history.getBody().contains(MERCHANT_A));

        // 越权：别家商户看不到本套餐的迁移历史
        Session other = loginAs(seedUser(MERCHANT_B, "price-history-other"));
        assertEquals(
                404,
                get("/api/console/plans/" + planId + "/price-migrations", other)
                        .getStatusCode()
                        .value());

        // 未登录
        assertEquals(
                401,
                rest.getForEntity("/api/console/plans/" + planId + "/price-migrations", String.class)
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("未登录访问价目接口返回 401")
    void rejectsAnonymous() {
        seedMerchant(MERCHANT_A);
        Session session = loginAs(seedUser(MERCHANT_A, "price-anon-user"));
        String planId = jsonField(
                post("/api/console/plans", session, planBody("ANON-" + UUID.randomUUID(), 9900))
                        .getBody(),
                "id");

        assertEquals(
                401,
                rest.getForEntity("/api/console/plans/" + planId + "/prices", String.class)
                        .getStatusCode()
                        .value());
    }

    private static String planBody(String code, long amountMinor) {
        return "{\"code\":\"" + code + "\",\"name\":\"套餐 " + code + "\",\"amountMinor\":" + amountMinor
                + ",\"currency\":\"CNY\",\"periodDays\":30,\"trialDays\":14}";
    }

    private static String priceBody(long amountMinor) {
        return "{\"amountMinor\":" + amountMinor + ",\"currency\":\"CNY\"}";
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
                .param("name", "控制台价目商户 " + id)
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
                new HttpEntity<>(
                        "{\"username\":\"" + merchantUsername + "\",\"password\":\"" + PASSWORD + "\"}", headers),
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
