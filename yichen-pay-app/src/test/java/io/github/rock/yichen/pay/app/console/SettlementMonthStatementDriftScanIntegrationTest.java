package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.sql.Date;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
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
 * 整月漂移体检（ADR 0107）：这个月已出的单，有几份和当期月报对不上。
 *
 * <p>用例盯五件事：全等就是全等（{@code rows} 为空、只计数）、{@code GONE} 排在 {@code DRIFT} 前面、
 * 体检的结论与单份自检逐字一致（同一段比对逻辑）、同一商户的多版本单拿到同一组当期数字、
 * 以及权限与参数校验（跨商户只给管理员，缺币种/越界 limit 都是 400）。</p>
 *
 * <p>每个用例用自己的币种：体检按「月份 + 币种」全量扫，共用币种会互相看见对方的单据
 * （同 M66-1 / M67-1 的做法）。</p>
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
class SettlementMonthStatementDriftScanIntegrationTest extends SettlementDiffGateSupport {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final YearMonth THIS_MONTH = YearMonth.now(ZONE);
    private static final String STATEMENTS_ENDPOINT = ENDPOINT + "/monthly/statements";
    private static final String SCAN_ENDPOINT = STATEMENTS_ENDPOINT + "/drift-scan";
    private static final String DRIFT_ENDPOINT = "/api/console/month-statements";
    private static final String PASSWORD = "merchant-pass";

    /** 每个用例一个币种，互不干扰。 */
    private static final String CURRENCY_SAME = "BVH";

    private static final String CURRENCY_MIXED = "BVI";
    private static final String CURRENCY_MULTI = "BVJ";
    private static final String CURRENCY_LIMIT = "BVK";
    private static final String CURRENCY_SCOPE = "BVL";

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("全是全等：rows 为空，四个计数各就各位")
    void reportsAllMatchedWithoutRows() {
        String cookie = loginAdmin();
        String first = unique("MRC-SCAN-SAME-A");
        String second = unique("MRC-SCAN-SAME-B");
        seedMerchant(first, "未变化甲");
        seedMerchant(second, "未变化乙");
        seedSettledBatch(first, CURRENCY_SAME, TODAY.minusDays(6), TODAY.minusDays(5), 5_000);
        seedSettledBatch(second, CURRENCY_SAME, TODAY.minusDays(4), TODAY.minusDays(3), 8_000);
        generate(cookie, first, CURRENCY_SAME);
        generate(cookie, second, CURRENCY_SAME);

        Map<String, Object> scan = scan(cookie, CURRENCY_SAME, "");
        assertEquals(THIS_MONTH.toString(), scan.get("month"));
        assertEquals(CURRENCY_SAME, scan.get("currency"));
        assertEquals(2, ((Number) scan.get("scanned")).intValue());
        assertEquals(2, ((Number) scan.get("matched")).intValue());
        assertEquals(0, ((Number) scan.get("drifted")).intValue());
        assertEquals(0, ((Number) scan.get("gone")).intValue());
        assertEquals(false, scan.get("truncated"));
        assertEquals(List.of(), scan.get("rows"), "体检只报不一致的，全等就是空清单");
    }

    @Test
    @DisplayName("冲红出 DRIFT、全退出 GONE：GONE 排在前面，DRIFT 的差异项与单份自检逐字一致")
    void reportsDriftedAndGoneWithGoneFirst() {
        String cookie = loginAdmin();
        String driftedMerchant = unique("MRC-SCAN-REV");
        String goneMerchant = unique("MRC-SCAN-GONE");
        seedMerchant(driftedMerchant, "冲红商户");
        seedMerchant(goneMerchant, "全退商户");
        seedSettledBatch(driftedMerchant, CURRENCY_MIXED, TODAY.minusDays(6), TODAY.minusDays(5), 6_000);
        String toReverse =
                seedSettledBatch(driftedMerchant, CURRENCY_MIXED, TODAY.minusDays(4), TODAY.minusDays(3), 4_000);
        String goneBatch =
                seedSettledBatch(goneMerchant, CURRENCY_MIXED, TODAY.minusDays(5), TODAY.minusDays(4), 7_000);
        String driftedStatement = generate(cookie, driftedMerchant, CURRENCY_MIXED);
        String goneStatement = generate(cookie, goneMerchant, CURRENCY_MIXED);

        reverseBatch(toReverse);
        refundToZero(goneBatch);

        Map<String, Object> scan = scan(cookie, CURRENCY_MIXED, "");
        assertEquals(2, ((Number) scan.get("scanned")).intValue());
        assertEquals(0, ((Number) scan.get("matched")).intValue());
        assertEquals(1, ((Number) scan.get("drifted")).intValue());
        assertEquals(1, ((Number) scan.get("gone")).intValue());

        List<Map<String, Object>> rows = (List<Map<String, Object>>) scan.get("rows");
        assertEquals(2, rows.size());
        assertEquals("GONE", rows.get(0).get("status"), "整批没了比数字变了更急，排前面");
        assertEquals(goneStatement, rows.get(0).get("statementId"));
        assertNull(rows.get(0).get("current"), "GONE 没有当期数字");
        assertEquals("DRIFT", rows.get(1).get("status"));
        assertEquals(driftedStatement, rows.get(1).get("statementId"));

        // 体检的一行必须与单份自检同构：把同一份单再用自检查一遍，逐字段相等
        Map<String, Object> single = drift(cookie, driftedStatement);
        assertEquals("DRIFT", single.get("status"));
        assertEquals(single.get("fields"), rows.get(1).get("fields"), "两处口径只能有一份实现");
        assertEquals(single.get("current"), rows.get(1).get("current"));
        Set<String> changed = ((List<Map<String, Object>>) rows.get(1).get("fields"))
                .stream().map(item -> (String) item.get("field")).collect(Collectors.toSet());
        assertEquals(Set.of("reversedCount", "reversedMinor", "netMinor", "eventCount"), changed, "出账侧没变就不该进差异清单");
    }

    @Test
    @DisplayName("同一商户的多版本单各占一行，拿到同一组当期数字")
    void sharesRecalculationAcrossVersions() {
        String cookie = loginAdmin();
        String merchantId = unique("MRC-SCAN-MULTI");
        seedMerchant(merchantId, "多版本商户");
        seedSettledBatch(merchantId, CURRENCY_MULTI, TODAY.minusDays(7), TODAY.minusDays(6), 5_000);
        String toReverse = seedSettledBatch(merchantId, CURRENCY_MULTI, TODAY.minusDays(5), TODAY.minusDays(4), 3_000);
        String first = generate(cookie, merchantId, CURRENCY_MULTI);

        // 冲红后内容变了 → 同一户同月同币种补发第二份（MULTI_VERSION 的来源）
        reverseBatch(toReverse);
        String second = generate(cookie, merchantId, CURRENCY_MULTI);
        assertNotEquals(first, second, "内容变了必须是新的一份");

        Map<String, Object> scan = scan(cookie, CURRENCY_MULTI, "");
        assertEquals(2, ((Number) scan.get("scanned")).intValue(), "两版都要扫到");
        assertEquals(1, ((Number) scan.get("drifted")).intValue(), "只有作废的那版还带着旧口径");
        assertEquals(1, ((Number) scan.get("matched")).intValue(), "补发的那版就是按当期口径出的");
        List<Map<String, Object>> rows = (List<Map<String, Object>>) scan.get("rows");
        assertEquals(1, rows.size());
        assertEquals(first, rows.get(0).get("statementId"), "漂移的是被冲红的那一版");
        assertEquals("DRIFT", rows.get(0).get("status"));

        // 重算按「商户 + 区间」聚合、与版本无关：补发那版自检为 MATCH，且当期侧与体检行逐字相同
        Map<String, Object> latest = drift(cookie, second);
        assertEquals("MATCH", latest.get("status"));
        assertEquals(latest.get("current"), rows.get(0).get("current"));
    }

    @Test
    @DisplayName("扫到上限即 truncated，不当作错误")
    void marksTruncatedAtLimit() {
        String cookie = loginAdmin();
        String first = unique("MRC-SCAN-LIM-A");
        String second = unique("MRC-SCAN-LIM-B");
        seedMerchant(first, "上限甲");
        seedMerchant(second, "上限乙");
        seedSettledBatch(first, CURRENCY_LIMIT, TODAY.minusDays(6), TODAY.minusDays(5), 2_000);
        seedSettledBatch(second, CURRENCY_LIMIT, TODAY.minusDays(4), TODAY.minusDays(3), 3_000);
        generate(cookie, first, CURRENCY_LIMIT);
        generate(cookie, second, CURRENCY_LIMIT);

        Map<String, Object> scan = scan(cookie, CURRENCY_LIMIT, "&limit=1");
        assertEquals(1, ((Number) scan.get("scanned")).intValue(), "只扫了上限那么多份");
        assertEquals(true, scan.get("truncated"), "还有没扫到的要显式说出来");
    }

    @Test
    @DisplayName("跨商户只看平台管理员：商户 403、未登录 401、缺币种与越界 limit 都是 400")
    void enforcesAdminScopeAndValidation() {
        String cookie = loginAdmin();
        seedSettledBatch("MRC-DEFAULT", CURRENCY_SCOPE, TODAY.minusDays(5), TODAY.minusDays(4), 3_000);

        String merchantCookie = loginMerchant("MRC-DEFAULT", unique("scan"));
        assertEquals(
                403,
                rest.exchange(
                                SCAN_ENDPOINT + "?month=" + THIS_MONTH + "&currency=" + CURRENCY_SCOPE,
                                HttpMethod.GET,
                                new HttpEntity<>(headers(merchantCookie)),
                                Map.class)
                        .getStatusCode()
                        .value(),
                "跨商户的体检，商户用户不该看到别家");

        assertEquals(
                401,
                rest.exchange(
                                SCAN_ENDPOINT + "?month=" + THIS_MONTH + "&currency=" + CURRENCY_SCOPE,
                                HttpMethod.GET,
                                new HttpEntity<>(new HttpHeaders()),
                                Map.class)
                        .getStatusCode()
                        .value());

        assertEquals(
                400,
                rest.exchange(
                                SCAN_ENDPOINT + "?month=" + THIS_MONTH,
                                HttpMethod.GET,
                                new HttpEntity<>(headers(cookie)),
                                Map.class)
                        .getStatusCode()
                        .value(),
                "缺币种无法分桶");

        assertEquals(
                400,
                rest.exchange(
                                SCAN_ENDPOINT + "?month=" + THIS_MONTH + "&currency=" + CURRENCY_SCOPE + "&limit=0",
                                HttpMethod.GET,
                                new HttpEntity<>(headers(cookie)),
                                Map.class)
                        .getStatusCode()
                        .value());

        assertEquals(
                400,
                rest.exchange(
                                SCAN_ENDPOINT + "?month=" + THIS_MONTH + "&currency=" + CURRENCY_SCOPE + "&limit=201",
                                HttpMethod.GET,
                                new HttpEntity<>(headers(cookie)),
                                Map.class)
                        .getStatusCode()
                        .value(),
                "一次最多扫 200 份单");
    }

    private Map<String, Object> scan(String cookie, String currency, String extraQuery) {
        String url = SCAN_ENDPOINT + "?month=" + THIS_MONTH + "&currency=" + currency + extraQuery;
        ResponseEntity<Map> response = rest.exchange(url, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value(), "体检应成功: " + response.getBody());
        return response.getBody();
    }

    private Map<String, Object> drift(String cookie, String statementId) {
        ResponseEntity<Map> response = rest.exchange(
                DRIFT_ENDPOINT + "/" + statementId + "/drift",
                HttpMethod.GET,
                new HttpEntity<>(headers(cookie)),
                Map.class);
        assertEquals(200, response.getStatusCode().value(), "单份自检应成功: " + response.getBody());
        return response.getBody();
    }

    private String generate(String cookie, String merchantId, String currency) {
        String body = "{\"merchantId\":\"" + merchantId + "\",\"currency\":\"" + currency + "\",\"month\":\""
                + THIS_MONTH + "\"}";
        ResponseEntity<Map> response = post(cookie, STATEMENTS_ENDPOINT, body);
        assertEquals(201, response.getStatusCode().value(), "出单应成功: " + response.getBody());
        Map<String, Object> statement = (Map<String, Object>) response.getBody().get("statement");
        return (String) statement.get("id");
    }

    /** 把已出账批次退成全退：净额归零后，月报口径里这家这个月就没有事件了。 */
    private void refundToZero(String batchId) {
        jdbc.sql(
                        """
                        UPDATE settlement_batch
                        SET refunded_minor = paid_minor, version = version + 1
                        WHERE id = :id
                        """)
                .param("id", batchId)
                .update();
    }

    /** 冲红绕开「必须走 settle 才能 reverse」的前置条件，直接改库把批次置终态。 */
    private void reverseBatch(String batchId) {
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
    }

    /** 直接落一条已出账批次：月报只读这些列，走完整支付链会引入与用例无关的前置条件。 */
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
