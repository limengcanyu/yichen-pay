package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.core.money.Money;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Currency;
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
 * 结算对账单（ADR 0096）：发给商户的那份数必须是快照。
 *
 * <p>用例盯着四件事：快照字段与批次一致（含生成时刻的状态）、批次事后被冲红不会改动旧快照、
 * CSV 能对着 Excel/脚本直接核、以及「能不能出」「谁能出」这两道门。</p>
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
class SettlementStatementIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final String SETTLEMENTS = "/api/console/settlements";
    private static final String PASSWORD = "merchant-pass";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDate FROM = LocalDate.now(ZONE).minusDays(1);
    private static final LocalDate TO = LocalDate.now(ZONE).plusDays(1);

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private PaymentApplicationService payments;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("对账单是快照：金额、凭证条数、生成时刻状态与明细行号都照批次抄下来")
    void generatesSnapshotWithItems() {
        String payment = paidPayment(10_000);
        refund(payment, 4_000);
        String cookie = loginAdmin();
        String batchId = settledBatch(cookie);

        ResponseEntity<Map> created = post(cookie, SETTLEMENTS + "/" + batchId + "/statements", "");
        assertEquals(201, created.getStatusCode().value(), "已出账批次应能出对账单: " + created.getBody());
        Map<String, Object> statement = header(created);
        assertTrue(((String) statement.get("id")).startsWith("SS-"));
        assertEquals(batchId, statement.get("batchId"));
        assertEquals("MRC-DEFAULT", statement.get("merchantId"));
        assertEquals("SETTLED", statement.get("batchStatus"), "快照要记住生成时是「已出账」");
        assertEquals("JE-SETTLE-" + batchId, statement.get("journalEntryNo"));
        assertNull(statement.get("reversalEntryNo"));
        assertEquals(10_000, ((Number) statement.get("paidMinor")).longValue());
        assertEquals(4_000, ((Number) statement.get("refundedMinor")).longValue());
        assertEquals(6_000, ((Number) statement.get("netMinor")).longValue());
        assertEquals(2, ((Number) statement.get("itemCount")).intValue());
        assertEquals("admin", statement.get("generatedBy"), "生成人要留痕");

        List<Map<String, Object>> items =
                (List<Map<String, Object>>) created.getBody().get("items");
        assertEquals(2, items.size());
        assertEquals(1, ((Number) items.get(0).get("lineNo")).intValue(), "行号从 1 连续递增，便于逐行核对");
        assertEquals(2, ((Number) items.get(1).get("lineNo")).intValue());
        assertEquals("PAYMENT", items.get(0).get("kind"), "明细按发生时间排序，先收款后退款");
        assertEquals(10_000, ((Number) items.get(0).get("amountMinor")).longValue());
        assertEquals("REFUND", items.get(1).get("kind"));
        assertEquals(4_000, ((Number) items.get(1).get("amountMinor")).longValue());
    }

    @Test
    @DisplayName("批次事后被冲红，旧快照一个字都不变；新生成的快照才记 REVERSED")
    void snapshotSurvivesReversal() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        String batchId = settledBatch(cookie);
        String statementId = (String) header(post(cookie, SETTLEMENTS + "/" + batchId + "/statements", ""))
                .get("id");

        assertEquals(
                200,
                post(cookie, SETTLEMENTS + "/" + batchId + "/reverse", "{\"reason\":\"区间选错\"}")
                        .getStatusCode()
                        .value());

        Map<String, Object> old = detail(cookie, statementId);
        Map<String, Object> oldHeader = (Map<String, Object>) old.get("statement");
        assertEquals("SETTLED", oldHeader.get("batchStatus"), "快照是当时发出去的那份数，不跟着批次改");
        assertNull(oldHeader.get("reversalEntryNo"));
        assertEquals(10_000, ((Number) oldHeader.get("netMinor")).longValue(), "只有一笔收款，净额就是它");
        assertEquals(1, ((List<?>) old.get("items")).size());

        ResponseEntity<Map> regenerated = post(cookie, SETTLEMENTS + "/" + batchId + "/statements", "");
        assertEquals(201, regenerated.getStatusCode().value());
        Map<String, Object> fresh = header(regenerated);
        assertNotEquals(statementId, fresh.get("id"), "补发是一份新快照，不是改旧的");
        assertEquals("REVERSED", fresh.get("batchStatus"));
        assertEquals("JE-UNSETTLE-" + batchId, fresh.get("reversalEntryNo"));
    }

    @Test
    @DisplayName("CSV 带 BOM、一行一条明细、元信息逐行冗余")
    void exportsCsv() {
        String payment = paidPayment(10_000);
        refund(payment, 4_000);
        String cookie = loginAdmin();
        String batchId = settledBatch(cookie);
        String statementId = (String) header(post(cookie, SETTLEMENTS + "/" + batchId + "/statements", ""))
                .get("id");

        ResponseEntity<byte[]> csv = rest.exchange(
                "/api/console/statements/" + statementId + "/export.csv",
                HttpMethod.GET,
                new HttpEntity<>(headers(cookie)),
                byte[].class);
        assertEquals(200, csv.getStatusCode().value());
        assertTrue(
                csv.getHeaders().getContentType().toString().startsWith("text/csv"),
                "内容类型应为 text/csv，实际: " + csv.getHeaders().getContentType());
        String body = new String(csv.getBody(), StandardCharsets.UTF_8);
        assertTrue(body.startsWith("\uFEFF"), "Excel 打开中文必须带 BOM");
        List<String> lines = body.substring(1).lines().toList();
        assertEquals(3, lines.size(), "表头 + 两条明细");
        assertEquals("对账单号,批次号,商户号,币种,期间起,期间止,批次状态,明细类型,凭证号,金额(分),发生时间", lines.get(0));
        assertTrue(lines.get(1).startsWith(statementId + "," + batchId + ",MRC-DEFAULT,CNY," + FROM + "," + TO));
        assertTrue(lines.get(1).contains(",SETTLED,PAYMENT,JE-PAY-"), "每一行都自带归属与状态: " + lines.get(1));
        assertTrue(lines.get(2).contains(",REFUND,JE-REFUND-"));
    }

    @Test
    @DisplayName("没认过的批次不能出对账单：DRAFT 409，作废后的批次也 409")
    void rejectsUnconfirmedBatch() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        String batchId = batchId(generate(cookie, FROM, TO));

        assertEquals(
                409,
                post(cookie, SETTLEMENTS + "/" + batchId + "/statements", "")
                        .getStatusCode()
                        .value(),
                "草稿的金额还会变，发出去必然打脸");

        assertEquals(
                200,
                post(cookie, SETTLEMENTS + "/" + batchId + "/void", "{\"reason\":\"区间选错\"}")
                        .getStatusCode()
                        .value());
        assertEquals(
                409,
                post(cookie, SETTLEMENTS + "/" + batchId + "/statements", "")
                        .getStatusCode()
                        .value(),
                "已作废的批次不对外");
    }

    @Test
    @DisplayName("商户自助：本商户批次可出，别人的批次 404，未登录 401")
    void scopesByMerchant() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        String batchId = confirmedBatch(cookie);

        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES ('MRC-OTHER-SS', 'mrc-other-ss', '别人家', 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO NOTHING
                        """)
                .update();
        String outsider = loginMerchant("MRC-OTHER-SS", "ss-outsider");
        assertEquals(
                404,
                post(outsider, SETTLEMENTS + "/" + batchId + "/statements", "")
                        .getStatusCode()
                        .value(),
                "越权与不存在统一 404");

        String owner = loginMerchant("MRC-DEFAULT", "ss-owner");
        ResponseEntity<Map> created = post(owner, SETTLEMENTS + "/" + batchId + "/statements", "");
        assertEquals(201, created.getStatusCode().value(), "商户可以给自己的批次要对账单: " + created.getBody());
        assertEquals("CONFIRMED", ((Map<String, Object>) created.getBody().get("statement")).get("batchStatus"));
        assertEquals("ss-owner", ((Map<String, Object>) created.getBody().get("statement")).get("generatedBy"));

        // 未登录也要先取 CSRF：否则 CSRF 过滤器先拦成 403，看不到 401 的真实语义
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        headers.add("X-XSRF-TOKEN", jsonField(csrf.getBody(), "token"));
        ResponseEntity<String> anonymous = rest.exchange(
                SETTLEMENTS + "/" + batchId + "/statements",
                HttpMethod.POST,
                new HttpEntity<>("{}", headers),
                String.class);
        assertEquals(401, anonymous.getStatusCode().value());
    }

    private Map<String, Object> header(ResponseEntity<Map> response) {
        return (Map<String, Object>) response.getBody().get("statement");
    }

    private Map<String, Object> detail(String cookie, String statementId) {
        ResponseEntity<Map> response = rest.exchange(
                "/api/console/statements/" + statementId, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value());
        return response.getBody();
    }

    /** 生成批次 → 确认，停在 CONFIRMED。 */
    private String confirmedBatch(String cookie) {
        String batchId = batchId(generate(cookie, FROM, TO));
        assertEquals(
                200,
                post(cookie, SETTLEMENTS + "/" + batchId + "/confirm", "")
                        .getStatusCode()
                        .value());
        return batchId;
    }

    /** 生成 → 确认 → 出账。 */
    private String settledBatch(String cookie) {
        String batchId = confirmedBatch(cookie);
        assertEquals(
                200,
                post(cookie, SETTLEMENTS + "/" + batchId + "/settle", "")
                        .getStatusCode()
                        .value());
        return batchId;
    }

    private ResponseEntity<Map> generate(String cookie, LocalDate from, LocalDate to) {
        return post(
                cookie,
                SETTLEMENTS,
                "{\"merchantId\":\"MRC-DEFAULT\",\"currency\":\"CNY\",\"periodStart\":\"" + from + "\",\"periodEnd\":\""
                        + to + "\"}");
    }

    private ResponseEntity<Map> post(String cookie, String path, String body) {
        HttpHeaders headers = headers(cookie);
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", csrfToken(cookie));
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    private static String batchId(ResponseEntity<Map> response) {
        assertEquals(201, response.getStatusCode().value(), "生成批次应成功: " + response.getBody());
        return (String) ((Map<String, Object>) response.getBody().get("batch")).get("id");
    }

    private String paidPayment(long amountMinor) {
        String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, unique("M"), Money.ofMinor(amountMinor, CNY), "结算对账单测试", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        return id;
    }

    private void refund(String paymentId, long amountMinor) {
        payments.refund(new PaymentApplicationService.RefundCommand(
                null, paymentId, Money.ofMinor(amountMinor, CNY), unique("RIDEM"), "结算对账单退款"));
    }

    private String loginMerchant(String merchantId, String username) {
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        """)
                .param("id", "USR-" + UUID.randomUUID())
                .param("merchantId", merchantId)
                .param("username", username)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
        return login(username, PASSWORD);
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private String loginAdmin() {
        return login("admin", "admin-pass");
    }

    private String login(String username, String password) {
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
        assertEquals(200, response.getStatusCode().value(), "登录应成功: " + username);
        return cookieHeader(cookies);
    }

    /** 已登录的 Cookie 里带 XSRF-TOKEN，写操作要回填到请求头。 */
    private static String csrfToken(String cookie) {
        for (String part : cookie.split("; ")) {
            if (part.startsWith("XSRF-TOKEN=")) {
                return part.substring("XSRF-TOKEN=".length());
            }
        }
        throw new IllegalStateException("登录响应里没有 XSRF-TOKEN: " + cookie);
    }

    private static void collectCookies(ResponseEntity<?> response, Map<String, String> cookies) {
        List<String> setCookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        if (setCookies == null) {
            return;
        }
        for (String raw : setCookies) {
            int eq = raw.indexOf('=');
            int semi = raw.indexOf(';');
            if (eq > 0) {
                cookies.put(raw.substring(0, eq), semi > eq ? raw.substring(eq + 1, semi) : raw.substring(eq + 1));
            }
        }
    }

    private static String cookieHeader(Map<String, String> cookies) {
        StringBuilder builder = new StringBuilder();
        cookies.forEach((name, value) -> {
            if (builder.length() > 0) {
                builder.append("; ");
            }
            builder.append(name).append('=').append(value);
        });
        return builder.toString();
    }

    private static String jsonField(String body, String field) {
        String needle = "\"" + field + "\":\"";
        int start = body.indexOf(needle);
        if (start < 0) {
            return "";
        }
        int from = start + needle.length();
        return body.substring(from, body.indexOf('"', from));
    }

    private static HttpHeaders headers(String cookie) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, cookie);
        return headers;
    }
}
