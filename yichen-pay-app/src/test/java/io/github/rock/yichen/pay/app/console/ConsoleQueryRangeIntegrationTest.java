package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import java.util.HashMap;
import java.util.Map;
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

/**
 * 查询参数的契约区间必须显式拒绝（ADR 0189）：越界 400 且点名参数，边界值不被误拒。
 *
 * <p>本期之前这些参数走的是静默钳制——{@code ?size=500} 拿到 200 + 100 条、{@code limit=-5}
 * 回落默认值，调用方无从察觉。这里守住三件事：越界必须是 400、错误体必须说清是哪个参数、
 * 合法边界（1 / 100 / 1000 / 200）不能被顺手拒掉。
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
class ConsoleQueryRangeIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private TestRestTemplate rest;

    @Test
    @DisplayName("size 越过 1..100 都 400，且错误体点名 size")
    void rejectsSizeOutOfRange() {
        Session admin = login();

        ResponseEntity<String> tooBig = get("/api/console/payments?size=101", admin);
        assertEquals(400, tooBig.getStatusCode().value(), "契约上限 100，101 必须拒绝");
        assertTrue(
                tooBig.getBody() != null && tooBig.getBody().contains("size"),
                () -> "错误体要点名 size，实际: " + tooBig.getBody());

        ResponseEntity<String> tooSmall = get("/api/console/payments?size=0", admin);
        assertEquals(400, tooSmall.getStatusCode().value(), "契约下限 1，0 必须拒绝");
    }

    @Test
    @DisplayName("page 负数 400，且错误体点名 page")
    void rejectsNegativePage() {
        Session admin = login();

        ResponseEntity<String> response = get("/api/console/payments?page=-1", admin);
        assertEquals(400, response.getStatusCode().value(), "契约 minimum 是 0，-1 必须拒绝");
        assertTrue(
                response.getBody() != null && response.getBody().contains("page"),
                () -> "错误体要点名 page，实际: " + response.getBody());
    }

    @Test
    @DisplayName("账本巡检 limit 越过 1..1000 返回 400")
    void rejectsLedgerLimitOutOfRange() {
        Session admin = login();

        ResponseEntity<String> response = get("/api/console/billing/ledger-integrity?limit=1001", admin);
        assertEquals(400, response.getStatusCode().value(), "契约上限 1000，1001 必须拒绝");
        assertTrue(
                response.getBody() != null && response.getBody().contains("limit"),
                () -> "错误体要点名 limit，实际: " + response.getBody());
    }

    @Test
    @DisplayName("结算列表 limit 越过 1..200 返回 400——原先这里直接透传，一个值都不判")
    void rejectsSettlementLimitOutOfRange() {
        Session admin = login();

        assertEquals(
                400,
                get("/api/console/settlements?limit=201", admin).getStatusCode().value());
        assertEquals(
                400,
                get("/api/console/settlements?limit=0", admin).getStatusCode().value());
    }

    @Test
    @DisplayName("结算月报 limit 负数不再回落默认值，而是 400——原先 -5 会拿到 200 条报表")
    void rejectsMonthlyLimitInsteadOfFallingBack() {
        Session admin = login();

        ResponseEntity<String> response = get("/api/console/settlements/monthly?limit=-5&month=2026-12", admin);
        assertEquals(400, response.getStatusCode().value(), "负数不该回落默认值");
    }

    @Test
    @DisplayName("结案台账 size 上限是 200（与分页端点的 100 不同），201 必须拒绝")
    void rejectsManualReviewSizeAboveOwnUpperBound() {
        Session admin = login();

        ResponseEntity<String> response = get("/api/console/manual-reviews?size=201", admin);
        assertEquals(400, response.getStatusCode().value());
        assertTrue(
                response.getBody() != null && response.getBody().contains("size"),
                () -> "错误体要点名 size，实际: " + response.getBody());
    }

    @Test
    @DisplayName("合法边界不被误拒：1 / 100 / 1000 / 200 与 page=0 都 200")
    void acceptsBoundaryValues() {
        Session admin = login();

        assertEquals(
                200,
                get("/api/console/payments?page=0&size=1", admin)
                        .getStatusCode()
                        .value(),
                "下界 size=1、page=0 必须放行");
        assertEquals(
                200,
                get("/api/console/payments?size=100", admin).getStatusCode().value(),
                "上界 size=100 必须放行");
        assertEquals(
                200,
                get("/api/console/billing/ledger-integrity?limit=1", admin)
                        .getStatusCode()
                        .value());
        assertEquals(
                200,
                get("/api/console/billing/ledger-integrity?limit=1000", admin)
                        .getStatusCode()
                        .value(),
                "上界 limit=1000 必须放行");
        assertEquals(
                200,
                get("/api/console/settlements?limit=200", admin).getStatusCode().value(),
                "上界 limit=200 必须放行");
        assertEquals(
                200,
                get("/api/console/manual-reviews?size=200", admin)
                        .getStatusCode()
                        .value(),
                "结案台账自己的上界 200 必须放行");
    }

    // ------------------------------------------------------------------ 辅助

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
        assertEquals(200, response.getStatusCode().value(), () -> "登录失败: " + response.getBody());
        collectCookies(response, cookies);
        return new Session(cookieHeader(cookies));
    }

    private ResponseEntity<String> get(String path, Session session) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    private static void collectCookies(ResponseEntity<String> response, Map<String, String> cookies) {
        var setCookie = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertNotNull(setCookie);
        for (String raw : setCookie) {
            String pair = raw.split(";", 2)[0];
            int eq = pair.indexOf('=');
            if (eq > 0) {
                cookies.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
        }
    }

    private static String cookieHeader(Map<String, String> cookies) {
        StringBuilder sb = new StringBuilder();
        cookies.forEach((k, v) -> sb.append(k).append('=').append(v).append("; "));
        return sb.toString();
    }

    /** 从 JSON 里取一个字符串字段，够用即可（不引额外依赖）。 */
    private static String jsonField(String body, String field) {
        assertNotNull(body);
        String needle = "\"" + field + "\":\"";
        int start = body.indexOf(needle);
        if (start < 0) {
            return null;
        }
        int from = start + needle.length();
        int end = body.indexOf('"', from);
        return end < 0 ? null : body.substring(from, end);
    }

    private record Session(String cookieHeader) {}
}
