package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Date;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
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
 * 出单覆盖概览（ADR 0103）：月末对一次「该出的单还有哪家没出」。
 *
 * <p>用例盯五件事：该出没出与已出并列（异常优先）、同商户多版本被看见、没有资金流却有单记额外、
 * 空月不是错误、以及这个视图只给平台管理员。</p>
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
class SettlementMonthStatementCoverageIntegrationTest extends SettlementDiffGateSupport {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final YearMonth THIS_MONTH = YearMonth.now(ZONE);
    private static final String COVERAGE_ENDPOINT = ENDPOINT + "/monthly/statements/coverage";
    private static final String GENERATE_ENDPOINT = ENDPOINT + "/monthly/statements";
    private static final String PASSWORD = "merchant-pass";

    /** 本类专用币种：覆盖表按币种切片，不能和别的测试类的 CNY/USD 数据混在一张表里。 */
    private static final String CURRENCY = "BND";

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("该出没出与已出并列：缺失排在前，计数与行对得上")
    void showsMissingNextToCovered() {
        String cookie = loginAdmin();
        String issuedMerchant = unique("MRC-COV-OK");
        String missingMerchant = unique("MRC-COV-GAP");
        seedMerchant(issuedMerchant, "已出单商户");
        seedMerchant(missingMerchant, "漏出单商户");
        seedSettledBatch(issuedMerchant, CURRENCY, TODAY.minusDays(5), TODAY.minusDays(4), 6_000);
        seedSettledBatch(missingMerchant, CURRENCY, TODAY.minusDays(4), TODAY.minusDays(3), 2_000);
        String statementId = generateAndId(cookie, issuedMerchant);

        Map<String, Object> coverage = coverage(cookie, "");
        assertEquals(THIS_MONTH.toString(), coverage.get("month"));
        assertEquals(CURRENCY, coverage.get("currency"));
        assertEquals(2, ((Number) coverage.get("expected")).intValue(), "两家都有结算资金");
        assertEquals(1, ((Number) coverage.get("covered")).intValue());
        assertEquals(1, ((Number) coverage.get("missing")).intValue());
        assertEquals(0, ((Number) coverage.get("multiVersion")).intValue());
        assertEquals(0, ((Number) coverage.get("extra")).intValue());
        assertEquals(false, coverage.get("truncated"));

        List<Map<String, Object>> rows = (List<Map<String, Object>>) coverage.get("rows");
        assertEquals(2, rows.size());
        assertEquals(missingMerchant, rows.get(0).get("merchantId"), "缺失排在前面，第一屏就是待办");
        assertEquals("MISSING", rows.get(0).get("status"));
        assertEquals(0, ((Number) rows.get(0).get("statementCount")).intValue());
        assertNull(rows.get(0).get("latestStatementId"), "没出单就没有最新单据");
        assertEquals(issuedMerchant, rows.get(1).get("merchantId"));
        assertEquals("COVERED", rows.get(1).get("status"));
        assertEquals(statementId, rows.get(1).get("latestStatementId"));
        assertEquals(6_000, ((Number) rows.get(1).get("latestNetMinor")).longValue());
    }

    @Test
    @DisplayName("同商户同月两份单据：记多版本并给出最新那份")
    void flagsMultipleVersions() {
        String cookie = loginAdmin();
        String merchantId = unique("MRC-COV-MULTI");
        seedMerchant(merchantId, "多版本商户");
        seedSettledBatch(merchantId, CURRENCY, TODAY.minusDays(5), TODAY.minusDays(4), 8_000);
        String toReverse = seedSettledBatch(merchantId, CURRENCY, TODAY.minusDays(3), TODAY.minusDays(2), 5_000);
        String firstId = generateAndId(cookie, merchantId);

        // 冲红一笔 → 再出一份，旧的那份按 ADR 0100 冻结不动
        reverseBatch(toReverse);
        String secondId = generateAndId(cookie, merchantId);
        assertFalse(firstId.equals(secondId), "内容变了就该是新单");

        Map<String, Object> coverage = coverage(cookie, "&merchantId=" + merchantId);
        assertEquals(1, ((Number) coverage.get("multiVersion")).intValue());
        assertEquals(0, ((Number) coverage.get("covered")).intValue());
        List<Map<String, Object>> rows = (List<Map<String, Object>>) coverage.get("rows");
        assertEquals(1, rows.size());
        assertEquals("MULTI_VERSION", rows.get(0).get("status"));
        assertEquals(2, ((Number) rows.get(0).get("statementCount")).intValue());
        assertEquals(secondId, rows.get(0).get("latestStatementId"), "最新那份才是要发出去的");
    }

    @Test
    @DisplayName("没有资金流却有单：记额外，不当作已覆盖")
    void flagsExtraStatements() {
        String cookie = loginAdmin();
        String merchantId = unique("MRC-COV-EXTRA");
        seedMerchant(merchantId, "冲红后商户");
        String batchId = seedSettledBatch(merchantId, CURRENCY, TODAY.minusDays(5), TODAY.minusDays(4), 7_000);
        generateAndId(cookie, merchantId);
        // 单据冻结之后这批发生全额退款：净额归零，归月口径里不再有他，但已发出的单还在
        refundToZero(batchId);

        Map<String, Object> coverage = coverage(cookie, "&merchantId=" + merchantId);
        assertEquals(1, ((Number) coverage.get("extra")).intValue());
        assertEquals(0, ((Number) coverage.get("expected")).intValue(), "净额归零后不再是应当出单的商户");
        List<Map<String, Object>> rows = (List<Map<String, Object>>) coverage.get("rows");
        assertEquals(1, rows.size());
        assertEquals("EXTRA", rows.get(0).get("status"));
        assertEquals(1, ((Number) rows.get(0).get("statementCount")).intValue());
        assertEquals(false, rows.get(0).get("expected"));
    }

    @Test
    @DisplayName("空月不是错误：200 与全 0 计数，不学打包那样 404")
    void emptyMonthIsZeroNotError() {
        String cookie = loginAdmin();
        String merchantId = unique("MRC-COV-NONE");
        seedMerchant(merchantId, "无单据商户");

        ResponseEntity<Map> response = rest.exchange(
                COVERAGE_ENDPOINT + "?month=" + THIS_MONTH + "&currency=" + CURRENCY + "&merchantId=" + merchantId,
                HttpMethod.GET,
                new HttpEntity<>(headers(cookie)),
                Map.class);
        assertEquals(200, response.getStatusCode().value(), "空表本身就是答案: " + response.getBody());
        Map<String, Object> coverage = response.getBody();
        assertEquals(0, ((Number) coverage.get("expected")).intValue());
        assertEquals(0, ((Number) coverage.get("covered")).intValue());
        assertEquals(0, ((Number) coverage.get("missing")).intValue());
        assertTrue(((List<?>) coverage.get("rows")).isEmpty());
    }

    @Test
    @DisplayName("只看平台管理员：商户用户 403，未登录 401，缺币种 400")
    void onlyPlatformAdminCanReadCoverage() {
        String cookie = loginAdmin();
        seedSettledBatch("MRC-DEFAULT", CURRENCY, TODAY.minusDays(5), TODAY.minusDays(4), 3_000);

        String merchantCookie = loginMerchant("MRC-DEFAULT", unique("cov"));
        ResponseEntity<Map> forbidden = rest.exchange(
                COVERAGE_ENDPOINT + "?month=" + THIS_MONTH + "&currency=" + CURRENCY,
                HttpMethod.GET,
                new HttpEntity<>(headers(merchantCookie)),
                Map.class);
        assertEquals(403, forbidden.getStatusCode().value(), "跨商户的运营视图，商户用户不该看到别家");

        // 未登录要先取 CSRF 才不会被拦成 403——GET 不需要，直接匿名
        ResponseEntity<String> anonymous = rest.exchange(
                COVERAGE_ENDPOINT + "?month=" + THIS_MONTH + "&currency=" + CURRENCY,
                HttpMethod.GET,
                new HttpEntity<>(new HttpHeaders()),
                String.class);
        assertEquals(401, anonymous.getStatusCode().value());

        assertEquals(
                400,
                rest.exchange(
                                COVERAGE_ENDPOINT + "?month=" + THIS_MONTH,
                                HttpMethod.GET,
                                new HttpEntity<>(headers(cookie)),
                                Map.class)
                        .getStatusCode()
                        .value(),
                "币种必填");
    }

    private Map<String, Object> coverage(String cookie, String extraQuery) {
        ResponseEntity<Map> response = rest.exchange(
                COVERAGE_ENDPOINT + "?month=" + THIS_MONTH + "&currency=" + CURRENCY + extraQuery,
                HttpMethod.GET,
                new HttpEntity<>(headers(cookie)),
                Map.class);
        assertEquals(200, response.getStatusCode().value(), "覆盖查询应成功: " + response.getBody());
        return response.getBody();
    }

    private String generateAndId(String cookie, String merchantId) {
        String body = "{\"merchantId\":\"" + merchantId + "\",\"currency\":\"" + CURRENCY + "\",\"month\":\""
                + THIS_MONTH + "\"}";
        ResponseEntity<Map> response = post(cookie, GENERATE_ENDPOINT, body);
        assertEquals(201, response.getStatusCode().value(), "出单应成功: " + response.getBody());
        Map<String, Object> statement = (Map<String, Object>) response.getBody().get("statement");
        return (String) statement.get("id");
    }

    /** 把已出账批次退成全退：净额归零，它是「没有资金流却有单」的现实来源。 */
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
