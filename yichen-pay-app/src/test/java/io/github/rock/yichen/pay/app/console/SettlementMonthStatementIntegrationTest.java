package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 月度对账单（ADR 0100）：把月报冻结成发给商户的那一份。
 *
 * <p>用例盯四件事：出单之后数字被冻结（后续冲红不改旧单）、内容没变时重复生成不产生第二份、
 * 没有资金流的月份不出空单、跨月冲红各归各月。</p>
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
class SettlementMonthStatementIntegrationTest extends SettlementDiffGateSupport {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final YearMonth THIS_MONTH = YearMonth.now(ZONE);
    private static final String MONTHLY_STATEMENTS = ENDPOINT + "/monthly/statements";
    private static final String PASSWORD = "merchant-pass";

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("按商户 + 币种出单：头是当月汇总，明细一行一条事件，CSV 带 BOM 与逐行元信息")
    void generatesMonthlySnapshot() {
        String cookie = loginAdmin();
        String first = seedSettledBatch("MRC-DEFAULT", "CNY", TODAY.minusDays(5), TODAY.minusDays(4), 7_000);
        String second = seedSettledBatch("MRC-DEFAULT", "CNY", TODAY.minusDays(3), TODAY.minusDays(2), 3_000);
        // 另一个币种不该混进来：月度对账单一张单只写一个币种
        seedSettledBatch("MRC-DEFAULT", "USD", TODAY.minusDays(3), TODAY.minusDays(2), 5_000);

        ResponseEntity<Map> created = generate(cookie, "MRC-DEFAULT", "CNY", THIS_MONTH.toString());
        assertEquals(201, created.getStatusCode().value(), "生成应成功: " + created.getBody());
        Map<String, Object> statement = (Map<String, Object>) created.getBody().get("statement");
        String statementId = (String) statement.get("id");
        assertTrue(statementId.startsWith("MS-"), "单据号前缀固定，便于人工辨认: " + statementId);
        assertEquals("MRC-DEFAULT", statement.get("merchantId"));
        assertEquals("默认商户", statement.get("merchantName"));
        assertEquals("CNY", statement.get("currency"));
        assertEquals(THIS_MONTH.toString(), statement.get("month"));
        assertEquals(THIS_MONTH.atDay(1).toString(), statement.get("monthStart"));
        assertEquals(THIS_MONTH.plusMonths(1).atDay(1).toString(), statement.get("monthEndExclusive"));
        assertEquals(2, ((Number) statement.get("settledCount")).intValue());
        assertEquals(10_000, ((Number) statement.get("settledMinor")).longValue());
        assertEquals(0, ((Number) statement.get("reversedCount")).intValue());
        assertEquals(10_000, ((Number) statement.get("netMinor")).longValue(), "净额只算本币种");
        assertEquals(2, ((Number) statement.get("eventCount")).intValue());

        List<Map<String, Object>> items =
                (List<Map<String, Object>>) created.getBody().get("items");
        assertEquals(2, items.size());
        assertEquals(1, ((Number) items.get(0).get("lineNo")).intValue(), "行号从 1 连续递增");
        assertTrue(items.stream().allMatch(item -> "SETTLE".equals(item.get("direction"))), "本月只有出账事件");
        assertTrue(items.stream().anyMatch(item -> first.equals(item.get("batchId"))), "明细里能看到批次号，追数能回到具体那一批");
        assertTrue(
                items.stream().anyMatch(item -> ("JE-SETTLE-" + second).equals(item.get("journalEntryNo"))),
                "出账凭证号进快照");

        ResponseEntity<byte[]> csv = rest.exchange(
                "/api/console/month-statements/" + statementId + "/export.csv",
                HttpMethod.GET,
                new HttpEntity<>(headers(cookie)),
                byte[].class);
        assertEquals(200, csv.getStatusCode().value());
        String body = new String(csv.getBody(), StandardCharsets.UTF_8);
        assertTrue(body.startsWith("\uFEFF"), "Excel 打开中文必须带 BOM");
        List<String> lines = body.substring(1).lines().toList();
        assertEquals(3, lines.size(), "表头 + 两条事件");
        assertEquals("单据号,商户号,月份,币种,方向,批次号,批次状态,结算期间起,结算期间止,金额(分),出账凭证号,冲红凭证号,发生时间", lines.get(0));
        assertTrue(
                lines.stream()
                        .skip(1)
                        .allMatch(line -> line.startsWith(statementId + ",MRC-DEFAULT," + THIS_MONTH + ",CNY,")),
                "每一行都自带单据号与商户，脱离上下文也能解释: " + lines);
    }

    @Test
    @DisplayName("出单即冻结：之后冲红同一批，已发出的那份数字不变，新的一份才反映冲红")
    void snapshotIsFrozen() {
        String cookie = loginAdmin();
        String batchId = seedSettledBatch("MRC-DEFAULT", "CNY", TODAY.minusDays(5), TODAY.minusDays(4), 8_000);
        Map<String, Object> original =
                (Map<String, Object>) generate(cookie, "MRC-DEFAULT", "CNY", THIS_MONTH.toString())
                        .getBody()
                        .get("statement");
        String statementId = (String) original.get("id");

        // 冲红要真的把批次置为 REVERSED：直接改库，绕开「必须走 settle 才能 reverse」的前置条件
        jdbc.sql(
                        """
                        UPDATE settlement_batch
                        SET status = 'REVERSED', settled_at = now(), reversed_at = now(),
                            journal_entry_no = :journalEntryNo, reversal_entry_no = :reversalEntryNo,
                            reversal_reason = '测试冲红', version = version + 1
                        WHERE id = :id
                        """)
                .param("journalEntryNo", "JE-SETTLE-" + batchId)
                .param("reversalEntryNo", "JE-UNSETTLE-" + batchId)
                .param("id", batchId)
                .update();

        Map<String, Object> reread = (Map<String, Object>) rest.exchange(
                        "/api/console/month-statements/" + statementId,
                        HttpMethod.GET,
                        new HttpEntity<>(headers(cookie)),
                        Map.class)
                .getBody()
                .get("statement");
        assertEquals(8_000, ((Number) reread.get("netMinor")).longValue(), "发出去的那份数不能跟着变");
        assertEquals(0, ((Number) reread.get("reversedCount")).intValue());

        // 冲红之后重新生成：指纹变了，补发新的一份，旧的仍在
        ResponseEntity<Map> regenerated = generate(cookie, "MRC-DEFAULT", "CNY", THIS_MONTH.toString());
        assertEquals(201, regenerated.getStatusCode().value());
        Map<String, Object> latest = (Map<String, Object>) regenerated.getBody().get("statement");
        assertNotEquals(statementId, latest.get("id"), "数字变了就要有新的一份");
        assertEquals(1, ((Number) latest.get("reversedCount")).intValue());
        assertEquals(0, ((Number) latest.get("netMinor")).longValue(), "出账 8000 减冲红 8000");

        List<Map<String, Object>> history = history(cookie, "MRC-DEFAULT", THIS_MONTH.toString(), "CNY");
        assertEquals(2, history.size(), "新旧两份都在，旧的那份是当时发出去的样子");
        assertEquals(latest.get("id"), history.get(0).get("id"), "按生成时间倒序，最新一份是当前口径");
    }

    @Test
    @DisplayName("同组多版本按生成时间编号：补发一次多一版，旧版仍标出「共几版」")
    void versionsAreNumberedWithinGroup() {
        String cookie = loginAdmin();
        String batchId = seedSettledBatch("MRC-DEFAULT", "CNY", TODAY.minusDays(5), TODAY.minusDays(4), 8_000);
        Map<String, Object> first = (Map<String, Object>) generate(cookie, "MRC-DEFAULT", "CNY", THIS_MONTH.toString())
                .getBody()
                .get("statement");
        String older = (String) first.get("id");
        // 第一版自己的组里只有一份
        assertEquals(1, ((Number) first.get("versionNo")).intValue());
        assertEquals(1, ((Number) first.get("versionCount")).intValue());

        jdbc.sql(
                        """
                        UPDATE settlement_batch
                        SET status = 'REVERSED', settled_at = now(), reversed_at = now(),
                            journal_entry_no = :journalEntryNo, reversal_entry_no = :reversalEntryNo,
                            reversal_reason = '测试冲红', version = version + 1
                        WHERE id = :id
                        """)
                .param("journalEntryNo", "JE-SETTLE-" + batchId)
                .param("reversalEntryNo", "JE-UNSETTLE-" + batchId)
                .param("id", batchId)
                .update();
        Map<String, Object> newer = (Map<String, Object>) generate(cookie, "MRC-DEFAULT", "CNY", THIS_MONTH.toString())
                .getBody()
                .get("statement");
        assertEquals(2, ((Number) newer.get("versionNo")).intValue(), "补发的那份是第 2 版");
        assertEquals(2, ((Number) newer.get("versionCount")).intValue());

        // 列表按生成时间倒序：第一行是最新版，第二行是旧版，两者都报「共 2 版」
        List<Map<String, Object>> history = history(cookie, "MRC-DEFAULT", THIS_MONTH.toString(), "CNY");
        assertEquals(2, history.size());
        assertEquals(newer.get("id"), history.get(0).get("id"));
        assertEquals(2, ((Number) history.get(0).get("versionNo")).intValue());
        assertEquals(1, ((Number) history.get(1).get("versionNo")).intValue());
        assertEquals(2, ((Number) history.get(1).get("versionCount")).intValue(), "旧版也要知道同组共有几版");

        // 详情同样要说得出「第几版」：只标在列表上等于点进去就丢信息
        Map<String, Object> detail = (Map<String, Object>) rest.exchange(
                        "/api/console/month-statements/" + older,
                        HttpMethod.GET,
                        new HttpEntity<>(headers(cookie)),
                        Map.class)
                .getBody()
                .get("statement");
        assertEquals(1, ((Number) detail.get("versionNo")).intValue());
        assertEquals(2, ((Number) detail.get("versionCount")).intValue());

        // 另一个币种是另一组：单份就是 1/1，不该被同月的 CNY 版本数带跑
        seedSettledBatch("MRC-DEFAULT", "USD", TODAY.minusDays(5), TODAY.minusDays(4), 3_000);
        Map<String, Object> usd = (Map<String, Object>) generate(cookie, "MRC-DEFAULT", "USD", THIS_MONTH.toString())
                .getBody()
                .get("statement");
        assertEquals(1, ((Number) usd.get("versionNo")).intValue());
        assertEquals(1, ((Number) usd.get("versionCount")).intValue());
    }

    @Test
    @DisplayName("内容没变时重复生成返回同一份：手抖点两次不该在商户那里变成两份凭证")
    void regenerationIsIdempotent() {
        String cookie = loginAdmin();
        seedSettledBatch("MRC-DEFAULT", "CNY", TODAY.minusDays(5), TODAY.minusDays(4), 6_000);

        Map<String, Object> first = (Map<String, Object>) generate(cookie, "MRC-DEFAULT", "CNY", THIS_MONTH.toString())
                .getBody()
                .get("statement");
        ResponseEntity<Map> again = generate(cookie, "MRC-DEFAULT", "CNY", THIS_MONTH.toString());
        Map<String, Object> second = (Map<String, Object>) again.getBody().get("statement");
        assertEquals(first.get("id"), second.get("id"), "同一份内容只有一个单据号");
        assertEquals(
                1, history(cookie, "MRC-DEFAULT", THIS_MONTH.toString(), "CNY").size());
    }

    @Test
    @DisplayName("没有资金流的月份/币种不出空单：409 而不是一张全零的对账单")
    void emptyMonthRejected() {
        String cookie = loginAdmin();
        seedSettledBatch("MRC-DEFAULT", "CNY", TODAY.minusDays(5), TODAY.minusDays(4), 6_000);

        ResponseEntity<Map> noCurrency = generate(cookie, "MRC-DEFAULT", "USD", THIS_MONTH.toString());
        assertEquals(409, noCurrency.getStatusCode().value(), "该币种当月没有资金");

        ResponseEntity<Map> emptyMonth =
                generate(cookie, "MRC-DEFAULT", "CNY", THIS_MONTH.minusMonths(2).toString());
        assertEquals(409, emptyMonth.getStatusCode().value(), "该月没有任何出账或冲红");
        assertTrue(history(cookie, "MRC-DEFAULT", THIS_MONTH.minusMonths(2).toString(), "CNY")
                .isEmpty());
    }

    @Test
    @DisplayName("商户切片：商户用户只能给自己的单，越权 404，管理员不传 merchantId 400，未登录 401")
    void scopesByMerchant() {
        String admin = loginAdmin();
        seedSettledBatch("MRC-DEFAULT", "CNY", TODAY.minusDays(5), TODAY.minusDays(4), 6_000);
        seedMerchant("MRC-MONTH-OWN", "月报商户");
        seedSettledBatch("MRC-MONTH-OWN", "CNY", TODAY.minusDays(5), TODAY.minusDays(4), 4_000);
        String own = (String) ((Map<String, Object>) generate(admin, "MRC-MONTH-OWN", "CNY", THIS_MONTH.toString())
                        .getBody()
                        .get("statement"))
                .get("id");

        String merchant = loginMerchant("MRC-MONTH-OWN", unique("mon"));
        // 请求体里塞别的商户号也没用：归属取登录态
        ResponseEntity<Map> forged = generate(merchant, "MRC-DEFAULT", "CNY", THIS_MONTH.toString());
        assertEquals(201, forged.getStatusCode().value(), "商户出的是自己的单");
        assertEquals(
                "MRC-MONTH-OWN",
                ((Map<String, Object>) forged.getBody().get("statement")).get("merchantId"),
                "请求体里的 merchantId 被忽略");

        ResponseEntity<Map> foreign = rest.exchange(
                "/api/console/month-statements/" + own,
                HttpMethod.GET,
                new HttpEntity<>(headers(loginMerchant("MRC-DEFAULT", unique("md")))),
                Map.class);
        assertEquals(404, foreign.getStatusCode().value(), "读别人的单与不存在同一语义");

        ResponseEntity<Map> noMerchant = generate(admin, null, "CNY", THIS_MONTH.toString());
        assertEquals(400, noMerchant.getStatusCode().value(), "管理员不指定商户无法出单");

        // 未登录：先取 CSRF 再 POST，否则会被 CSRF 拦成 403，测不到鉴权
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        HttpHeaders anonymousHeaders = new HttpHeaders();
        anonymousHeaders.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        anonymousHeaders.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        anonymousHeaders.add("X-XSRF-TOKEN", jsonField(csrf.getBody(), "token"));
        ResponseEntity<Map> anonymous = rest.exchange(
                MONTHLY_STATEMENTS,
                HttpMethod.POST,
                new HttpEntity<>(
                        "{\"merchantId\":\"MRC-DEFAULT\",\"currency\":\"CNY\",\"month\":\"" + THIS_MONTH + "\"}",
                        anonymousHeaders),
                Map.class);
        assertEquals(401, anonymous.getStatusCode().value(), "对账单是商户自己的账，未登录不给看也不给生成");
    }

    @Test
    @DisplayName("跨月冲红各归各月：上月出账一份，本月冲红一份且净额为负")
    void crossMonthReversalSplitsIntoTwoStatements() {
        String cookie = loginAdmin();
        YearMonth previous = THIS_MONTH.minusMonths(1);
        String batchId = seedSettledBatch("MRC-DEFAULT", "CNY", previous.atDay(3), previous.atDay(9), 12_000);
        jdbc.sql("UPDATE settlement_batch SET settled_at = :at WHERE id = :id")
                .param(
                        "at",
                        Timestamp.from(
                                previous.atDay(20).atTime(10, 0).atZone(ZONE).toInstant()))
                .param("id", batchId)
                .update();
        jdbc.sql(
                        """
                        UPDATE settlement_batch
                        SET status = 'REVERSED', reversed_at = now(),
                            journal_entry_no = :journalEntryNo, reversal_entry_no = :reversalEntryNo,
                            reversal_reason = '跨月冲红', version = version + 1
                        WHERE id = :id
                        """)
                .param("journalEntryNo", "JE-SETTLE-" + batchId)
                .param("reversalEntryNo", "JE-UNSETTLE-" + batchId)
                .param("id", batchId)
                .update();

        Map<String, Object> lastMonth =
                (Map<String, Object>) generate(cookie, "MRC-DEFAULT", "CNY", previous.toString())
                        .getBody()
                        .get("statement");
        assertEquals(1, ((Number) lastMonth.get("settledCount")).intValue(), "出账留在出账月");
        assertEquals(0, ((Number) lastMonth.get("reversedCount")).intValue());
        assertEquals(12_000, ((Number) lastMonth.get("netMinor")).longValue());

        Map<String, Object> thisMonth =
                (Map<String, Object>) generate(cookie, "MRC-DEFAULT", "CNY", THIS_MONTH.toString())
                        .getBody()
                        .get("statement");
        assertEquals(0, ((Number) thisMonth.get("settledCount")).intValue());
        assertEquals(1, ((Number) thisMonth.get("reversedCount")).intValue(), "冲红算在冲红那个月");
        assertEquals(-12_000, ((Number) thisMonth.get("netMinor")).longValue(), "当月净出账可以是负数");
    }

    private ResponseEntity<Map> generate(String cookie, String merchantId, String currency, String month) {
        String body = "{\"merchantId\":"
                + (merchantId == null ? "null" : "\"" + merchantId + "\"")
                + ",\"currency\":\"" + currency + "\",\"month\":\"" + month + "\"}";
        return post(cookie, MONTHLY_STATEMENTS, body);
    }

    private List<Map<String, Object>> history(String cookie, String merchantId, String month, String currency) {
        ResponseEntity<List> response = rest.exchange(
                MONTHLY_STATEMENTS + "?merchantId=" + merchantId + "&month=" + month + "&currency=" + currency,
                HttpMethod.GET,
                new HttpEntity<>(headers(cookie)),
                List.class);
        assertEquals(200, response.getStatusCode().value(), "历史查询应成功: " + response.getBody());
        return (List<Map<String, Object>>) response.getBody();
    }

    /** 直接落一条已出账批次：对账单只读这两列，走完整支付链会引入与用例无关的前置条件。 */
    private String seedSettledBatch(
            String merchantId, String currency, LocalDate periodStart, LocalDate periodEnd, long paidMinor) {
        String id = unique("STB");
        jdbc.sql(
                        """
                        INSERT INTO settlement_batch (id, merchant_id, currency, period_start, period_end,
                                                      paid_minor, refunded_minor, item_count, status,
                                                      created_at, updated_at, version, settled_at,
                                                      journal_entry_no)
                        VALUES (:id, :merchantId, :currency, :periodStart, :periodEnd,
                                :paidMinor, 0, 1, 'SETTLED', now(), now(), 0, now(), :journalEntryNo)
                        """)
                .param("id", id)
                .param("merchantId", merchantId)
                .param("currency", currency)
                .param("periodStart", Date.valueOf(periodStart))
                .param("periodEnd", Date.valueOf(periodEnd))
                .param("paidMinor", paidMinor)
                .param("journalEntryNo", "JE-SETTLE-" + id)
                .update();
        return id;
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
}
