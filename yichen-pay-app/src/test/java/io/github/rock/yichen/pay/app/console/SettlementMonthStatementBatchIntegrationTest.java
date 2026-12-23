package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Date;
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
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 月度对账单批量出单（ADR 0101）：月末一次把这个月该发的单都发出去。
 *
 * <p>用例盯四件事：不传商户号时枚举当月有资金流的全部商户、重复跑不会产生第二份单、
 * 显式列表里的无资金流商户记跳过而不报错、以及批量入口只对平台管理员开放。</p>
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
class SettlementMonthStatementBatchIntegrationTest extends SettlementDiffGateSupport {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final YearMonth THIS_MONTH = YearMonth.now(ZONE);
    private static final String BATCH_ENDPOINT = ENDPOINT + "/monthly/statements/batch";
    private static final String LIST_ENDPOINT = ENDPOINT + "/monthly/statements";
    private static final String PASSWORD = "merchant-pass";

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("不传商户号：当月有资金流的商户各出一份，重复跑全部复用不产生第二份")
    void enumeratesEveryMerchantWithActivity() {
        String cookie = loginAdmin();
        seedMerchant("MRC-BATCH-B", "批量商户B");
        seedMerchant("MRC-BATCH-C", "批量商户C");
        seedSettledBatch("MRC-DEFAULT", "CNY", TODAY.minusDays(6), TODAY.minusDays(5), 7_000);
        seedSettledBatch("MRC-BATCH-B", "CNY", TODAY.minusDays(4), TODAY.minusDays(3), 4_000);
        seedSettledBatch("MRC-BATCH-C", "CNY", TODAY.minusDays(4), TODAY.minusDays(3), 2_000);
        // 别的币种不混进来：一批只处理一个币种
        seedSettledBatch("MRC-BATCH-C", "USD", TODAY.minusDays(4), TODAY.minusDays(3), 9_000);

        ResponseEntity<Map> first = post(cookie, BATCH_ENDPOINT, batchBody("CNY", null, null));
        assertEquals(201, first.getStatusCode().value(), "批量出单应成功: " + first.getBody());
        Map<String, Object> batch = first.getBody();
        assertEquals(THIS_MONTH.toString(), batch.get("month"));
        assertEquals("CNY", batch.get("currency"));
        assertEquals(3, ((Number) batch.get("requested")).intValue(), "三个商户当月都有 CNY 资金流");
        assertEquals(3, ((Number) batch.get("created")).intValue());
        assertEquals(0, ((Number) batch.get("reused")).intValue());
        assertEquals(0, ((Number) batch.get("skipped")).intValue());
        assertEquals(0, ((Number) batch.get("failed")).intValue());

        List<Map<String, Object>> items = (List<Map<String, Object>>) batch.get("items");
        assertEquals(3, items.size(), "逐户都给结论");
        assertEquals(
                List.of("MRC-BATCH-B", "MRC-BATCH-C", "MRC-DEFAULT"),
                items.stream().map(item -> item.get("merchantId")).toList(),
                "按商户号枚举返回，运营对数不会跳");
        assertTrue(
                items.stream()
                        .allMatch(item -> "CREATED".equals(item.get("status"))
                                && ((String) item.get("statementId")).startsWith("MS-")),
                "新建的每一户都带单据号: " + items);

        ResponseEntity<Map> again = post(cookie, BATCH_ENDPOINT, batchBody("CNY", null, null));
        assertEquals(201, again.getStatusCode().value());
        Map<String, Object> second = again.getBody();
        assertEquals(3, ((Number) second.get("requested")).intValue());
        assertEquals(0, ((Number) second.get("created")).intValue(), "内容没变，不该多出第二份");
        assertEquals(3, ((Number) second.get("reused")).intValue());

        // 每户确实只有一份：批量不该绕开单份的指纹幂等
        for (String merchantId : List.of("MRC-DEFAULT", "MRC-BATCH-B", "MRC-BATCH-C")) {
            assertEquals(1, history(cookie, merchantId).size(), merchantId + " 当月应只有一份月度对账单");
        }
    }

    @Test
    @DisplayName("显式给商户号：只处理这些，当月没有资金流的记跳过，不当失败")
    void explicitListSkipsMerchantsWithoutActivity() {
        String cookie = loginAdmin();
        seedMerchant("MRC-BATCH-EMPTY", "无资金流商户");
        seedSettledBatch("MRC-DEFAULT", "CNY", TODAY.minusDays(5), TODAY.minusDays(4), 6_000);

        ResponseEntity<Map> response = post(
                cookie,
                BATCH_ENDPOINT,
                batchBody("CNY", "\"merchantIds\":[\"MRC-DEFAULT\",\"MRC-BATCH-EMPTY\",\"MRC-DEFAULT\"]", null));
        assertEquals(201, response.getStatusCode().value(), response.getBody().toString());
        Map<String, Object> batch = response.getBody();
        assertEquals(2, ((Number) batch.get("requested")).intValue(), "重复的商户号只算一次");
        assertEquals(1, ((Number) batch.get("created")).intValue());
        assertEquals(1, ((Number) batch.get("skipped")).intValue());
        assertEquals(0, ((Number) batch.get("failed")).intValue());

        List<Map<String, Object>> items = (List<Map<String, Object>>) batch.get("items");
        Map<String, Object> skipped = items.get(1);
        assertEquals("MRC-BATCH-EMPTY", skipped.get("merchantId"));
        assertEquals("SKIPPED", skipped.get("status"));
        assertNull(skipped.get("statementId"));
        assertTrue(
                ((String) skipped.get("message")).contains("没有") && ((String) skipped.get("message")).contains("结算资金"),
                "跳过要给原因，运营才知道是「没资金」而不是「出错」: " + skipped);
    }

    @Test
    @DisplayName("显式列表里有不存在的商户：整体 404，一份单都不出")
    void unknownMerchantRejectsWholeBatch() {
        String cookie = loginAdmin();
        seedSettledBatch("MRC-DEFAULT", "CNY", TODAY.minusDays(5), TODAY.minusDays(4), 6_000);

        ResponseEntity<Map> response =
                post(cookie, BATCH_ENDPOINT, batchBody("CNY", "\"merchantIds\":[\"MRC-DEFAULT\",\"MRC-GHOST\"]", null));
        assertEquals(404, response.getStatusCode().value(), "写错商户号要立刻知道，不能静默出一半: " + response.getBody());
        assertTrue(history(cookie, "MRC-DEFAULT").isEmpty(), "整批拒绝，不能顺手把有资金的那户也出了");
    }

    @Test
    @DisplayName("批量入口只给平台管理员：商户用户 403，未登录 401")
    void onlyPlatformAdminCanBatch() {
        String cookie = loginAdmin();
        seedSettledBatch("MRC-DEFAULT", "CNY", TODAY.minusDays(5), TODAY.minusDays(4), 6_000);

        String merchant = loginMerchant("MRC-DEFAULT", unique("batch"));
        ResponseEntity<Map> forbidden = post(merchant, BATCH_ENDPOINT, batchBody("CNY", null, null));
        assertEquals(403, forbidden.getStatusCode().value(), "商户用户只能给自己出一份，不能批量");
        assertTrue(history(cookie, "MRC-DEFAULT").isEmpty(), "被拒的请求不能落单");

        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        HttpHeaders anonymousHeaders = new HttpHeaders();
        anonymousHeaders.setContentType(MediaType.APPLICATION_JSON);
        anonymousHeaders.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        anonymousHeaders.add("X-XSRF-TOKEN", jsonField(csrf.getBody(), "token"));
        ResponseEntity<Map> anonymous = rest.exchange(
                BATCH_ENDPOINT,
                HttpMethod.POST,
                new HttpEntity<>(batchBody("CNY", null, null), anonymousHeaders),
                Map.class);
        assertEquals(401, anonymous.getStatusCode().value(), "对账单不能匿名生成");
    }

    @Test
    @DisplayName("上限即护栏：limit 越界或一次超过 500 户都 400")
    void rejectsOutOfRangeRequests() {
        String cookie = loginAdmin();
        seedSettledBatch("MRC-DEFAULT", "CNY", TODAY.minusDays(5), TODAY.minusDays(4), 6_000);

        assertEquals(
                400,
                post(cookie, BATCH_ENDPOINT, batchBody("CNY", null, 0))
                        .getStatusCode()
                        .value(),
                "limit 至少 1");
        assertEquals(
                400,
                post(cookie, BATCH_ENDPOINT, batchBody("CNY", null, 501))
                        .getStatusCode()
                        .value(),
                "一次最多 500 户");
        assertEquals(
                400,
                post(cookie, BATCH_ENDPOINT, "{\"currency\":\"CNY\"}")
                        .getStatusCode()
                        .value(),
                "月份必填");
    }

    private String batchBody(String currency, String extra, Integer limit) {
        return "{\"currency\":\"" + currency + "\",\"month\":\"" + THIS_MONTH + "\""
                + (extra == null ? "" : "," + extra)
                + (limit == null ? "" : ",\"limit\":" + limit)
                + "}";
    }

    private List<Map<String, Object>> history(String cookie, String merchantId) {
        ResponseEntity<List> response = rest.exchange(
                LIST_ENDPOINT + "?merchantId=" + merchantId + "&month=" + THIS_MONTH + "&currency=CNY",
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
