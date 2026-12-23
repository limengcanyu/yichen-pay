package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * 月度对账单漂移自检（ADR 0105）：这份单当初的数，和「按现在的数据重算」的数差在哪。
 *
 * <p>用例盯四件事：没变化就是 {@code MATCH}（差异清单为空）、事后冲红是 {@code DRIFT}
 * （差异项逐项给出、快照侧仍是旧值）、净额归零后是 {@code GONE}（不是「差一点」而是「没有了」）、
 * 以及权限与单据详情一致（商户只看自己，越权 404）。</p>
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
class SettlementMonthStatementDriftIntegrationTest extends SettlementDiffGateSupport {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final YearMonth THIS_MONTH = YearMonth.now(ZONE);
    private static final String STATEMENTS_ENDPOINT = ENDPOINT + "/monthly/statements";
    private static final String PASSWORD = "merchant-pass";

    /** 本类专用币种：月报按币种分桶，不能和别的测试类的 CNY/USD/BND 数据混在一张表里。 */
    private static final String CURRENCY = "BVG";

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("生成后没有任何变化：MATCH，差异清单为空，两侧数字一致")
    void matchesWhenNothingChanged() {
        String cookie = loginAdmin();
        String merchantId = unique("MRC-DRF-SAME");
        seedMerchant(merchantId, "未变化商户");
        seedSettledBatch(merchantId, CURRENCY, TODAY.minusDays(5), TODAY.minusDays(4), 6_000);
        String statementId = generateAndId(cookie, merchantId);

        Map<String, Object> drift = drift(cookie, statementId);
        assertEquals("MATCH", drift.get("status"));
        assertEquals(statementId, drift.get("statementId"));
        assertEquals(merchantId, drift.get("merchantId"));
        assertEquals(THIS_MONTH.toString(), drift.get("month"));
        assertEquals(CURRENCY, drift.get("currency"));
        assertEquals(List.of(), drift.get("fields"), "没有差异就是空清单，不是省略字段");

        Map<String, Object> stored = (Map<String, Object>) drift.get("stored");
        Map<String, Object> current = (Map<String, Object>) drift.get("current");
        assertEquals(1, ((Number) stored.get("settledCount")).intValue());
        assertEquals(6_000, ((Number) stored.get("settledMinor")).longValue());
        assertEquals(0, ((Number) stored.get("reversedCount")).intValue());
        assertEquals(6_000, ((Number) stored.get("netMinor")).longValue());
        assertEquals(1, ((Number) stored.get("eventCount")).intValue());
        assertEquals(stored, current, "两侧应当逐个字段相等");

        // 只读：再查一次结果一模一样
        assertEquals(drift, drift(cookie, statementId));
    }

    @Test
    @DisplayName("批次事后冲红：DRIFT，差异项逐项给出，快照侧仍是旧值")
    void reportsDriftAfterReversal() {
        String cookie = loginAdmin();
        String merchantId = unique("MRC-DRF-REV");
        seedMerchant(merchantId, "冲红商户");
        seedSettledBatch(merchantId, CURRENCY, TODAY.minusDays(6), TODAY.minusDays(5), 6_000);
        String toReverse = seedSettledBatch(merchantId, CURRENCY, TODAY.minusDays(4), TODAY.minusDays(3), 4_000);
        String statementId = generateAndId(cookie, merchantId);

        reverseBatch(toReverse);

        Map<String, Object> drift = drift(cookie, statementId);
        assertEquals("DRIFT", drift.get("status"));

        Map<String, Object> stored = (Map<String, Object>) drift.get("stored");
        Map<String, Object> current = (Map<String, Object>) drift.get("current");
        assertEquals(0, ((Number) stored.get("reversedCount")).intValue(), "快照侧不动：那笔冲红发生在出单之后");
        assertEquals(10_000, ((Number) stored.get("netMinor")).longValue());
        assertEquals(1, ((Number) current.get("reversedCount")).intValue());
        assertEquals(4_000, ((Number) current.get("reversedMinor")).longValue());
        assertEquals(6_000, ((Number) current.get("netMinor")).longValue());
        assertEquals(3, ((Number) current.get("eventCount")).intValue(), "两笔出账 + 一笔冲红");

        List<Map<String, Object>> fields = (List<Map<String, Object>>) drift.get("fields");
        Set<String> changed =
                fields.stream().map(item -> (String) item.get("field")).collect(Collectors.toSet());
        assertEquals(Set.of("reversedCount", "reversedMinor", "netMinor", "eventCount"), changed, "出账侧没变就不该出现在差异清单里");
        Map<String, Object> reversedMinor = fields.stream()
                .filter(item -> "reversedMinor".equals(item.get("field")))
                .findFirst()
                .orElseThrow();
        assertEquals(0, ((Number) reversedMinor.get("stored")).longValue());
        assertEquals(4_000, ((Number) reversedMinor.get("current")).longValue());
    }

    @Test
    @DisplayName("净额归零后重算已无该币种事件：GONE，当期侧为 null")
    void reportsGoneWhenNothingLeft() {
        String cookie = loginAdmin();
        String merchantId = unique("MRC-DRF-GONE");
        seedMerchant(merchantId, "全退商户");
        String batchId = seedSettledBatch(merchantId, CURRENCY, TODAY.minusDays(5), TODAY.minusDays(4), 7_000);
        String statementId = generateAndId(cookie, merchantId);

        refundToZero(batchId);

        Map<String, Object> drift = drift(cookie, statementId);
        assertEquals("GONE", drift.get("status"), "不是「差一点」，是这个月对这家什么都不剩");
        assertNull(drift.get("current"), "当期侧没有数字可给");
        assertEquals(List.of(), drift.get("fields"), "没有当期数字就谈不上逐项差异");
        Map<String, Object> stored = (Map<String, Object>) drift.get("stored");
        assertEquals(7_000, ((Number) stored.get("netMinor")).longValue(), "快照侧仍然保留当时那份");
    }

    @Test
    @DisplayName("权限与单据详情一致：本商户可看、越权 404、未登录 401、单据不存在 404")
    void enforcesStatementScope() {
        String cookie = loginAdmin();
        String merchantId = unique("MRC-DRF-SCOPE");
        seedMerchant(merchantId, "切片商户");
        seedSettledBatch(merchantId, CURRENCY, TODAY.minusDays(5), TODAY.minusDays(4), 3_000);
        String statementId = generateAndId(cookie, merchantId);

        String ownerCookie = loginMerchant(merchantId, unique("drf"));
        assertEquals(
                200,
                rest.exchange(driftUrl(statementId), HttpMethod.GET, new HttpEntity<>(headers(ownerCookie)), Map.class)
                        .getStatusCode()
                        .value(),
                "商户自己那份的漂移，商户恰恰最需要看");

        String otherCookie = loginMerchant("MRC-DEFAULT", unique("drf"));
        assertEquals(
                404,
                rest.exchange(driftUrl(statementId), HttpMethod.GET, new HttpEntity<>(headers(otherCookie)), Map.class)
                        .getStatusCode()
                        .value(),
                "越权与不存在统一 404");

        assertEquals(
                401,
                rest.exchange(driftUrl(statementId), HttpMethod.GET, new HttpEntity<>(new HttpHeaders()), Map.class)
                        .getStatusCode()
                        .value());

        assertEquals(
                404,
                rest.exchange(driftUrl("MS-NOT-EXIST"), HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class)
                        .getStatusCode()
                        .value(),
                "单据不存在也是 404，不泄漏「单据存在但没权限」");
    }

    private String driftUrl(String statementId) {
        return "/api/console/month-statements/" + statementId + "/drift";
    }

    private Map<String, Object> drift(String cookie, String statementId) {
        ResponseEntity<Map> response =
                rest.exchange(driftUrl(statementId), HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value(), "漂移查询应成功: " + response.getBody());
        assertTrue(response.getBody().containsKey("status"), "三态必须显式给出");
        return response.getBody();
    }

    private String generateAndId(String cookie, String merchantId) {
        String body = "{\"merchantId\":\"" + merchantId + "\",\"currency\":\"" + CURRENCY + "\",\"month\":\""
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
