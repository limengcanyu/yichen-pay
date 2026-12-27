package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import java.util.HashMap;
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

/**
 * 控制台「商户不存在」的唯一出口（ADR 0193）：9 个按商户写的入口一律 404 + 同一条 message，
 * 不再出现 400（createUser / createApiKey）、500（plans 外键违约）与 trim 不一致。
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
class ConsoleMerchantGuardIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String MERCHANT_OK = "MRC-GUARD-OK";
    private static final String MERCHANT_NOPE = "MRC-GUARD-NOPE";
    private static final String NOT_FOUND_MESSAGE = "商户不存在: " + MERCHANT_NOPE;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("路径变量里的未知商户：密钥、状态、配额、Webhook 一律 404")
    void unknownMerchantInPathIsNotFound() {
        Session admin = login("admin", "admin-pass");

        ResponseEntity<String> apiKey =
                post("/api/console/merchants/" + MERCHANT_NOPE + "/api-keys", admin, "{\"name\":\"k1\"}");
        assertNotFound(apiKey);

        ResponseEntity<String> status =
                post("/api/console/merchants/" + MERCHANT_NOPE + "/status", admin, "{\"status\":\"SUSPENDED\"}");
        assertNotFound(status);

        ResponseEntity<String> quota =
                post("/api/console/merchants/" + MERCHANT_NOPE + "/quota", admin, "{\"rateLimitPerMinute\":10}");
        assertNotFound(quota);

        ResponseEntity<String> webhook = put(
                "/api/console/merchants/" + MERCHANT_NOPE + "/webhook",
                admin,
                "{\"endpoint\":\"https://example.test/hook\",\"secret\":\"s3cr3t\"}");
        assertNotFound(webhook);
    }

    @Test
    @DisplayName("请求体里的未知商户：建用户由 400 改判 404")
    void unknownMerchantInUserBodyIsNotFound() {
        Session admin = login("admin", "admin-pass");
        ResponseEntity<String> response = post(
                "/api/console/users",
                admin,
                "{\"merchantId\":\""
                        + MERCHANT_NOPE
                        + "\",\"username\":\"u"
                        + UUID.randomUUID().toString().substring(0, 8)
                        + "\",\"password\":\"pass-123\"}");
        assertNotFound(response);
    }

    @Test
    @DisplayName("结算与月度出单的未知商户 404，不再靠用例层兜底")
    void unknownMerchantInSettlementBodiesIsNotFound() {
        Session admin = login("admin", "admin-pass");

        ResponseEntity<String> settlement = post(
                "/api/console/settlements",
                admin,
                "{\"merchantId\":\""
                        + MERCHANT_NOPE
                        + "\",\"currency\":\"CNY\",\"periodStart\":\"2026-01-01\",\"periodEnd\":\"2026-02-01\"}");
        assertNotFound(settlement);

        ResponseEntity<String> month = post(
                "/api/console/settlements/monthly/statements",
                admin,
                "{\"merchantId\":\"" + MERCHANT_NOPE + "\",\"currency\":\"CNY\",\"month\":\"2026-01\"}");
        assertNotFound(month);

        seedMerchant(MERCHANT_OK);
        ResponseEntity<String> batch = post(
                "/api/console/settlements/monthly/statements/batch",
                admin,
                "{\"currency\":\"CNY\",\"month\":\"2026-01\",\"merchantIds\":[\""
                        + MERCHANT_OK
                        + "\",\""
                        + MERCHANT_NOPE
                        + "\"]}");
        assertNotFound(batch);
    }

    @Test
    @DisplayName("建套餐传未知商户：由外键违约的 500 改判 404")
    void unknownMerchantInPlanBodyIsNotFound() {
        Session admin = login("admin", "admin-pass");
        ResponseEntity<String> response = post(
                "/api/console/plans",
                admin,
                "{\"code\":\"GUARD-"
                        + UUID.randomUUID().toString().substring(0, 8)
                        + "\",\"name\":\"守卫套餐\",\"amountMinor\":9900,\"currency\":\"CNY\","
                        + "\"periodDays\":30,\"trialDays\":14,\"merchantId\":\""
                        + MERCHANT_NOPE
                        + "\"}");
        assertNotFound(response);
    }

    @Test
    @DisplayName("商户号前后带空格被归一化：判存在与写库用同一个值")
    void trimsMerchantIdOnce() {
        seedMerchant(MERCHANT_OK);
        Session admin = login("admin", "admin-pass");

        // 结算区间内没有可结算凭证 → 409；能走到 409 说明商户已经判过存在（不是 404）
        ResponseEntity<String> settlement = post(
                "/api/console/settlements",
                admin,
                "{\"merchantId\":\" "
                        + MERCHANT_OK
                        + " \",\"currency\":\"CNY\",\"periodStart\":\"2026-01-01\",\"periodEnd\":\"2026-02-01\"}");
        assertEquals(409, settlement.getStatusCode().value(), () -> "应为区间内无凭证: " + settlement.getBody());

        String code = "TRIM-" + UUID.randomUUID().toString().substring(0, 8);
        ResponseEntity<String> plan = post(
                "/api/console/plans",
                admin,
                "{\"code\":\"" + code + "\",\"name\":\"归一化套餐\",\"amountMinor\":9900,\"currency\":\"CNY\","
                        + "\"periodDays\":30,\"trialDays\":14,\"merchantId\":\" " + MERCHANT_OK + " \"}");
        assertEquals(201, plan.getStatusCode().value(), () -> "带空格也应命中商户: " + plan.getBody());
        assertEquals(MERCHANT_OK, jsonField(plan.getBody(), "merchantId"));
    }

    @Test
    @DisplayName("存在商户照旧可写：判定不会把正常路径挡掉")
    void knownMerchantStillWorks() {
        seedMerchant(MERCHANT_OK);
        Session admin = login("admin", "admin-pass");
        String username = "guard-" + UUID.randomUUID().toString().substring(0, 8);

        ResponseEntity<String> user = post(
                "/api/console/users",
                admin,
                "{\"merchantId\":\"" + MERCHANT_OK + "\",\"username\":\"" + username + "\",\"password\":\"pass-123\"}");
        assertEquals(201, user.getStatusCode().value(), () -> "建用户失败: " + user.getBody());
        assertEquals(MERCHANT_OK, jsonField(user.getBody(), "merchantId"));

        ResponseEntity<String> keys = get("/api/console/merchants/" + MERCHANT_OK + "/api-keys", admin);
        assertEquals(200, keys.getStatusCode().value());
        assertNotNull(keys.getBody());
    }

    private static void assertNotFound(ResponseEntity<String> response) {
        assertEquals(404, response.getStatusCode().value(), () -> "应为 404: " + response.getBody());
        String message = jsonField(response.getBody(), "message");
        assertEquals(NOT_FOUND_MESSAGE, message, () -> "message 不一致: " + response.getBody());
        assertTrue(message.startsWith("商户不存在: "));
    }

    private void seedMerchant(String id) {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO NOTHING
                        """)
                .param("id", id)
                .param("code", id)
                .param("name", "守卫商户 " + id)
                .update();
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
        return send(HttpMethod.POST, path, session, body);
    }

    private ResponseEntity<String> put(String path, Session session, String body) {
        return send(HttpMethod.PUT, path, session, body);
    }

    private ResponseEntity<String> send(HttpMethod method, String path, Session session, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        return rest.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }

    private static void collectCookies(ResponseEntity<String> response, Map<String, String> cookies) {
        for (String header : response.getHeaders().getOrDefault(HttpHeaders.SET_COOKIE, java.util.List.of())) {
            String pair = header.split(";", 2)[0];
            int eq = pair.indexOf('=');
            if (eq > 0) {
                cookies.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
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
