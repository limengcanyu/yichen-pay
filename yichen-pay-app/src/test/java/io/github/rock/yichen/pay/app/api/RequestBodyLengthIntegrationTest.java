package io.github.rock.yichen.pay.app.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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

/**
 * 请求体文本的长度上限必须显式拒绝（ADR 0192）。
 *
 * <p>改造前这里每一条都是 500：`requireText` 只判非空，列宽是唯一执行者，
 * `DataIntegrityViolationException` 没有处理器，超长请求体一路冒到 `/error`，
 * 调用方看到「服务端故障」而真实原因是「多了一个字符」，重试永远不成功。
 *
 * <p>每个字段都成对验证「多一个字符 400」与「恰好等于列宽通过」：只测 400 无法区分
 * 「宽度判定正确」与「判定过严、把合法值也挡了」，而后者对被拒的合法请求同样是静默失效。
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
class RequestBodyLengthIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String API_KEY = "platform-test-key";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("支付单商户订单号与幂等键超长返回 400 并指名表列名，边界长度照常下单")
    void rejectsOverlongPaymentFields() {
        String tooLongOrderNo = "M-" + "9".repeat(63);
        ResponseEntity<String> orderNoRejected =
                postApi("/api/payments", paymentBody(tooLongOrderNo, "IDEM-" + UUID.randomUUID()));
        assertEquals(400, orderNoRejected.getStatusCode().value(), orderNoRejected.getBody());
        assertTrue(body(orderNoRejected).contains("payment_order.merchant_order_no"), body(orderNoRejected));
        assertTrue(body(orderNoRejected).contains("最多 64 字"), body(orderNoRejected));
        assertTrue(body(orderNoRejected).contains("实收 65 字"), body(orderNoRejected));
        assertEquals(0L, count("SELECT COUNT(*) FROM payment_order"), "超长请求不该落库");

        String exactOrderNo = "M-" + "9".repeat(62);
        ResponseEntity<String> created = postApi("/api/payments", paymentBody(exactOrderNo, "IDEM-OK-1"));
        assertEquals(201, created.getStatusCode().value(), created.getBody());
        assertEquals(1L, count("SELECT COUNT(*) FROM payment_order"));

        ResponseEntity<String> keyRejected = postApi("/api/payments", paymentBody("M-SECOND", "K".repeat(129)));
        assertEquals(400, keyRejected.getStatusCode().value(), keyRejected.getBody());
        assertTrue(body(keyRejected).contains("payment_order.idempotency_key"), body(keyRejected));
        assertEquals(1L, count("SELECT COUNT(*) FROM payment_order"), "第二个超长请求同样不该落库");
    }

    @Test
    @DisplayName("订阅客户号与套餐编码超长返回 400，边界长度照常建订阅")
    void rejectsOverlongSubscriptionFields() {
        ResponseEntity<String> customerRejected =
                postApi("/api/subscriptions", subscriptionBody("C-" + "1".repeat(63), "PRO"));
        assertEquals(400, customerRejected.getStatusCode().value(), customerRejected.getBody());
        assertTrue(body(customerRejected).contains("subscription.customer_id"), body(customerRejected));

        ResponseEntity<String> planRejected = postApi("/api/subscriptions", subscriptionBody("C-1001", "P".repeat(65)));
        assertEquals(400, planRejected.getStatusCode().value(), planRejected.getBody());
        assertTrue(body(planRejected).contains("subscription.plan_code"), body(planRejected));
        assertEquals(0L, count("SELECT COUNT(*) FROM subscription"));

        ResponseEntity<String> created = postApi("/api/subscriptions", subscriptionBody("C-" + "1".repeat(62), "PRO"));
        assertEquals(201, created.getStatusCode().value(), created.getBody());
        assertEquals(1L, count("SELECT COUNT(*) FROM subscription"));
    }

    @Test
    @DisplayName("渠道流水 bizNo 超长返回 400，不靠列宽兜底")
    void rejectsOverlongStatementBizNo() {
        String body = "[{\"kind\":\"PAYMENT\",\"bizNo\":\"" + "B".repeat(129)
                + "\",\"amountMinor\":1000,\"currency\":\"CNY\",\"status\":\"SUCCEEDED\","
                + "\"occurredAt\":\"2026-01-01T00:00:00Z\"}]";
        ResponseEntity<String> rejected = postApi("/api/reconciliation/statements?provider=fake", body);
        assertEquals(400, rejected.getStatusCode().value(), rejected.getBody());
        assertTrue(body(rejected).contains("channel_statement.biz_no"), body(rejected));
        assertEquals(0L, count("SELECT COUNT(*) FROM channel_statement"));
    }

    @Test
    @DisplayName("开放 API 的工单处理说明超过 200 字返回 400，恰好 200 字才轮到「工单不存在」")
    void rejectsOverlongTicketRemark() {
        ResponseEntity<String> rejected = postApi("/api/reconciliation/tickets/TKT-NOT-EXIST/resolve", remarkBody(201));
        assertEquals(400, rejected.getStatusCode().value(), rejected.getBody());
        assertTrue(body(rejected).contains("处理说明不能超过 200 字"), body(rejected));

        ResponseEntity<String> boundary = postApi("/api/reconciliation/tickets/TKT-NOT-EXIST/resolve", remarkBody(200));
        assertEquals(404, boundary.getStatusCode().value(), boundary.getBody());
    }

    @Test
    @DisplayName("控制台商户编码与名称超长返回 400，边界长度照常建商户")
    void rejectsOverlongMerchantFields() {
        Session session = loginAsAdmin();

        ResponseEntity<String> codeRejected = postConsole(
                "/api/console/merchants", session, "{\"code\":\"" + "c".repeat(65) + "\",\"name\":\"超长编码\"}");
        assertEquals(400, codeRejected.getStatusCode().value(), codeRejected.getBody());
        assertTrue(body(codeRejected).contains("merchant.code"), body(codeRejected));

        ResponseEntity<String> nameRejected = postConsole(
                "/api/console/merchants",
                session,
                "{\"code\":\"" + unique("MRC") + "\",\"name\":\"" + "名".repeat(129) + "\"}");
        assertEquals(400, nameRejected.getStatusCode().value(), nameRejected.getBody());
        assertTrue(body(nameRejected).contains("merchant.name"), body(nameRejected));

        ResponseEntity<String> created = postConsole(
                "/api/console/merchants",
                session,
                "{\"code\":\"" + "d".repeat(64) + "\",\"name\":\"" + "名".repeat(128) + "\"}");
        assertEquals(201, created.getStatusCode().value(), created.getBody());
        assertNotNull(body(created));
    }

    @Test
    @DisplayName("迁移单批上限越界返回 400，且先于「套餐不存在」判定——不静默钳制")
    void rejectsOutOfRangeMigrationLimit() {
        Session session = loginAsAdmin();

        ResponseEntity<String> zero = postConsole(
                "/api/console/plans/PLAN-NOT-EXIST/price-migrations",
                session,
                "{\"fromPriceId\":\"P1\",\"toPriceId\":\"P2\",\"limit\":0}");
        assertEquals(400, zero.getStatusCode().value(), zero.getBody());
        assertTrue(body(zero).contains("单批上限必须在 1..1000 之间"), body(zero));

        ResponseEntity<String> tooBig = postConsole(
                "/api/console/plans/PLAN-NOT-EXIST/price-migrations",
                session,
                "{\"fromPriceId\":\"P1\",\"toPriceId\":\"P2\",\"limit\":1001}");
        assertEquals(400, tooBig.getStatusCode().value(), tooBig.getBody());
        assertTrue(body(tooBig).contains("单批上限必须在 1..1000 之间"), body(tooBig));

        // 合法上限不再挡路，落到套餐不存在
        ResponseEntity<String> inRange = postConsole(
                "/api/console/plans/PLAN-NOT-EXIST/price-migrations",
                session,
                "{\"fromPriceId\":\"P1\",\"toPriceId\":\"P2\",\"limit\":1000}");
        assertEquals(404, inRange.getStatusCode().value(), inRange.getBody());
    }

    // ------------------------------------------------------------------ 构造与请求

    private static String paymentBody(String merchantOrderNo, String idempotencyKey) {
        return "{\"merchantOrderNo\":\"" + merchantOrderNo + "\",\"amountMinor\":1000,"
                + "\"currency\":\"CNY\",\"subject\":\"列宽测试\",\"idempotencyKey\":\"" + idempotencyKey + "\"}";
    }

    private static String subscriptionBody(String customerId, String planCode) {
        // 账期必须以当前时间为基准，写死日期会在日期过去后变成「试用结束早于创建时间」的另一条 400
        Instant now = Instant.now();
        return "{\"customerId\":\"" + customerId + "\",\"planCode\":\"" + planCode + "\","
                + "\"amountMinor\":9900,\"currency\":\"CNY\","
                + "\"periodStart\":\"" + now + "\","
                + "\"periodEnd\":\"" + now.plus(180, ChronoUnit.DAYS) + "\","
                + "\"trialEnd\":\"" + now.plus(14, ChronoUnit.DAYS) + "\"}";
    }

    private static String remarkBody(int length) {
        return "{\"remark\":\"" + "说".repeat(length) + "\"}";
    }

    private static String body(ResponseEntity<String> response) {
        return response.getBody() == null ? "" : response.getBody();
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private long count(String sql) {
        Long value = jdbc.sql(sql).query(Long.class).single();
        return value == null ? 0L : value;
    }

    private ResponseEntity<String> postApi(String path, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-API-Key", API_KEY);
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }

    private ResponseEntity<String> postConsole(String path, Session session, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        headers.setContentType(MediaType.APPLICATION_JSON);
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }

    private Session loginAsAdmin() {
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
        assertEquals(200, response.getStatusCode().value(), () -> "管理员登录失败: " + response.getBody());
        collectCookies(response, cookies);
        return new Session(cookieHeader(cookies), cookies.getOrDefault("XSRF-TOKEN", token));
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
            return body.substring(start + 1, body.indexOf('"', start + 1));
        }
        int end = start;
        while (end < body.length() && ",}".indexOf(body.charAt(end)) < 0) {
            end++;
        }
        return body.substring(start, end).trim();
    }

    private record Session(String cookieHeader, String csrfToken) {}
}
