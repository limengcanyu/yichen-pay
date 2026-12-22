package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.core.money.Money;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * 结算月报（ADR 0099）：跨批次按**资金发生时间**归月。
 *
 * <p>用例盯的是三件容易做错的事：跨月冲红必须落在冲红那个月（不是出账月）、净额为 0 的批次不进统计
 * （它们不产生凭证）、月份边界按 {@code yichen.reconciliation.zone} 而不是 UTC。</p>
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
class SettlementMonthlyReportIntegrationTest extends SettlementDiffGateSupport {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Currency USD = Currency.getInstance("USD");
    private static final String MONTHLY = ENDPOINT + "/monthly";
    private static final YearMonth THIS_MONTH = YearMonth.now(ZONE);

    @Test
    @DisplayName("当月出账按币种分桶汇总，事件流带方向，CSV 带 BOM 且元信息逐行冗余")
    void rollsUpByCurrency() {
        String payment = paidPayment(10_000);
        refund(payment, 4_000);
        String cookie = loginAdmin();
        String cnyBatch = settleBatch(cookie, "MRC-DEFAULT", "CNY", TODAY.minusDays(1), TODAY.plusDays(1));
        String usdBatch = settleBatch(cookie, "MRC-DEFAULT", "USD", TODAY.minusDays(1), TODAY.plusDays(1), 5_000);

        Map<String, Object> view = monthly(cookie, THIS_MONTH.toString(), null);
        assertEquals(THIS_MONTH.toString(), view.get("month"));

        List<Map<String, Object>> totals = (List<Map<String, Object>>) view.get("totals");
        assertEquals(2, totals.size(), "两个币种各自一行，不折算成一个数");
        Map<String, Object> cny = totals.stream()
                .filter(bucket -> "CNY".equals(bucket.get("currency")))
                .findFirst()
                .orElseThrow();
        assertEquals(1, ((Number) cny.get("settledCount")).intValue());
        assertEquals(6_000, ((Number) cny.get("settledMinor")).longValue());
        assertEquals(0, ((Number) cny.get("reversedCount")).intValue());
        assertEquals(6_000, ((Number) cny.get("netMinor")).longValue());
        assertEquals("CNY", totals.get(0).get("currency"), "按币种名升序，前端布局稳定");
        assertEquals("USD", totals.get(1).get("currency"));
        assertEquals(5_000, ((Number) totals.get(1).get("netMinor")).longValue());

        List<Map<String, Object>> events = (List<Map<String, Object>>) view.get("events");
        assertEquals(2, events.size());
        assertTrue(events.stream()
                .anyMatch(e -> cnyBatch.equals(e.get("batchId")) && "SETTLE".equals(e.get("direction"))));
        assertTrue(events.stream().anyMatch(e -> usdBatch.equals(e.get("batchId"))));
        Map<String, Object> cnyEvent = events.stream()
                .filter(e -> cnyBatch.equals(e.get("batchId")))
                .findFirst()
                .orElseThrow();
        assertEquals(6_000, ((Number) cnyEvent.get("netMinor")).longValue());
        assertEquals("SETTLED", cnyEvent.get("batchStatus"));
        assertEquals("JE-SETTLE-" + cnyBatch, cnyEvent.get("journalEntryNo"));
        assertEquals("默认商户", cnyEvent.get("merchantName"), "商户名实时从 merchant 表取");

        ResponseEntity<byte[]> csv = rest.exchange(
                MONTHLY + "/export.csv?month=" + THIS_MONTH,
                HttpMethod.GET,
                new HttpEntity<>(headers(cookie)),
                byte[].class);
        assertEquals(200, csv.getStatusCode().value());
        String body = new String(csv.getBody(), StandardCharsets.UTF_8);
        assertTrue(body.startsWith("\uFEFF"), "Excel 打开中文必须带 BOM");
        List<String> lines = body.substring(1).lines().toList();
        assertEquals(3, lines.size(), "表头 + 两条事件");
        assertEquals("月份,商户号,商户名,币种,期间起,期间止,方向,金额(分),批次状态,出账凭证号,冲红凭证号,批次号,发生时间", lines.get(0));
        assertTrue(
                lines.stream().anyMatch(line -> line.startsWith(THIS_MONTH + ",MRC-DEFAULT,默认商户,CNY,")),
                "每一行都自带月份与商户，脱离上下文也能解释: " + lines);
    }

    @Test
    @DisplayName("跨月冲红：出账留在出账月，冲红计入冲红月，两个月方向相反")
    void reversalLandsInItsOwnMonth() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        String batchId = settleBatch(cookie, "MRC-DEFAULT", "CNY", TODAY.minusDays(1), TODAY.plusDays(1));

        YearMonth previous = THIS_MONTH.minusMonths(1);
        YearMonth current = THIS_MONTH;

        // 把出账时间挪到上个月，冲红保持在本月：就是「上月出账、本月退回」的真实形状
        jdbc.sql("UPDATE settlement_batch SET settled_at = :at WHERE id = :id")
                .param(
                        "at",
                        Timestamp.from(
                                previous.atDay(20).atTime(10, 0).atZone(ZONE).toInstant()))
                .param("id", batchId)
                .update();
        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/reverse", "{\"reason\":\"渠道退款\"}")
                        .getStatusCode()
                        .value());

        Map<String, Object> lastMonth = monthly(cookie, previous.toString(), null);
        Map<String, Object> lastBucket = onlyBucket(lastMonth);
        assertEquals(1, ((Number) lastBucket.get("settledCount")).intValue(), "出账留上个月");
        assertEquals(0, ((Number) lastBucket.get("reversedCount")).intValue(), "冲红不算在上个月");
        assertEquals(10_000, ((Number) lastBucket.get("netMinor")).longValue());

        Map<String, Object> thisMonth = monthly(cookie, current.toString(), null);
        Map<String, Object> thisBucket = onlyBucket(thisMonth);
        assertEquals(0, ((Number) thisBucket.get("settledCount")).intValue());
        assertEquals(1, ((Number) thisBucket.get("reversedCount")).intValue(), "冲红落在冲红的那个月");
        assertEquals(-10_000, ((Number) thisBucket.get("netMinor")).longValue(), "当月净出账可以是负数");

        Map<String, Object> event = ((List<Map<String, Object>>) thisMonth.get("events")).get(0);
        assertEquals("REVERSE", event.get("direction"));
        assertEquals("REVERSED", event.get("batchStatus"));
        assertEquals("JE-UNSETTLE-" + batchId, event.get("reversalEntryNo"));
    }

    @Test
    @DisplayName("净额为 0 的批次不进月报：它不产生凭证，账本上没有资金流")
    void zeroNetBatchExcluded() {
        String payment = paidPayment(10_000);
        refund(payment, 10_000);
        String cookie = loginAdmin();
        String batchId = settleBatch(cookie, "MRC-DEFAULT", "CNY", TODAY.minusDays(1), TODAY.plusDays(1));
        assertEquals("SETTLED", batchStatus(cookie, batchId), "零额批次仍然可以出账，只是不产生凭证");
        assertEquals(0, countEntry("JE-SETTLE-" + batchId));

        Map<String, Object> view = monthly(cookie, THIS_MONTH.toString(), null);
        assertTrue(((List<Object>) view.get("totals")).isEmpty(), "没有资金流的月份不给币种桶");
        assertTrue(((List<Object>) view.get("events")).isEmpty(), "零额批次不出现在事件流里");
    }

    @Test
    @DisplayName("按商户切片：管理员可传 merchantId 收窄，商户不存在 404，未登录 401")
    void scopesByMerchant() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        settleBatch(cookie, "MRC-DEFAULT", "CNY", TODAY.minusDays(1), TODAY.plusDays(1));

        seedMerchant("MRC-MONTH-OTHER", "隔壁商户");
        seedSettledBatch("MRC-MONTH-OTHER", "CNY", TODAY.minusDays(5), TODAY.minusDays(4), 7_000, Instant.now());

        Map<String, Object> all = monthly(cookie, THIS_MONTH.toString(), null);
        assertEquals(2, ((List<Object>) all.get("events")).size(), "管理员默认看全平台");

        Map<String, Object> other = monthly(cookie, THIS_MONTH.toString(), "MRC-MONTH-OTHER");
        List<Map<String, Object>> events = (List<Map<String, Object>>) other.get("events");
        assertEquals(1, events.size());
        assertEquals("MRC-MONTH-OTHER", events.get(0).get("merchantId"));
        assertEquals("隔壁商户", events.get(0).get("merchantName"));

        ResponseEntity<Map> missing = rest.exchange(
                MONTHLY + "?merchantId=MRC-NOPE", HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(404, missing.getStatusCode().value(), "商户不存在与越权同一语义");

        ResponseEntity<Map> anonymous =
                rest.exchange(MONTHLY, HttpMethod.GET, new HttpEntity<>(new HttpHeaders()), Map.class);
        assertEquals(401, anonymous.getStatusCode().value(), "月报是商户自己的账，未登录不给看");
    }

    @Test
    @DisplayName("月份边界按上海时区：当月 1 日 00:30 出账算本月，按 UTC 会错判成上月")
    void monthBoundaryUsesReconciliationZone() {
        String cookie = loginAdmin();
        LocalDate firstDay = THIS_MONTH.atDay(1);
        Instant earlyMorning = firstDay.atTime(0, 30).atZone(ZONE).toInstant();
        String batchId = seedSettledBatch(
                "MRC-DEFAULT", "CNY", firstDay.minusDays(2), firstDay.minusDays(1), 3_000, earlyMorning);

        assertTrue(batchIds(monthly(cookie, THIS_MONTH.toString(), null)).contains(batchId), "上海时间 00:30 属于当月");
        assertFalse(
                batchIds(monthly(cookie, THIS_MONTH.minusMonths(1).toString(), null))
                        .contains(batchId),
                "按 UTC 这一刻是上月最后一天 16:30，会被错算到上个月");
    }

    /** 生成 → 确认 → 出账，期间的业务日区间覆盖今天，净额由期间内凭证决定。 */
    private String settleBatch(String cookie, String merchantId, String currency, LocalDate from, LocalDate to) {
        return settleBatch(cookie, merchantId, currency, from, to, 0);
    }

    private String settleBatch(
            String cookie, String merchantId, String currency, LocalDate from, LocalDate to, long amountMinor) {
        if (amountMinor > 0) {
            String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                    null,
                    unique("M"),
                    Money.ofMinor(amountMinor, Currency.getInstance(currency)),
                    "月报测试",
                    unique("IDEM")));
            payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        }
        ResponseEntity<Map> created = post(
                cookie,
                ENDPOINT,
                "{\"merchantId\":\"" + merchantId + "\",\"currency\":\"" + currency + "\",\"periodStart\":\"" + from
                        + "\",\"periodEnd\":\"" + to + "\"}");
        assertEquals(201, created.getStatusCode().value(), "生成应成功: " + created.getBody());
        String batchId = (String) ((Map<String, Object>) created.getBody().get("batch")).get("id");
        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/confirm", "")
                        .getStatusCode()
                        .value());
        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/settle", "")
                        .getStatusCode()
                        .value());
        return batchId;
    }

    private void refund(String paymentId, long amountMinor) {
        payments.refund(new PaymentApplicationService.RefundCommand(
                null, paymentId, Money.ofMinor(amountMinor, Currency.getInstance("CNY")), unique("RIDEM"), "月报测试退款"));
    }

    /** 直接落一条已出账批次：月报只读这两列，连接支付链造数会引入与用例无关的前置条件。 */
    private String seedSettledBatch(
            String merchantId,
            String currency,
            LocalDate periodStart,
            LocalDate periodEnd,
            long paidMinor,
            Instant settledAt) {
        String id = unique("STB");
        jdbc.sql(
                        """
                        INSERT INTO settlement_batch (id, merchant_id, currency, period_start, period_end,
                                                      paid_minor, refunded_minor, item_count, status,
                                                      created_at, updated_at, version, settled_at)
                        VALUES (:id, :merchantId, :currency, :periodStart, :periodEnd,
                                :paidMinor, 0, 1, 'SETTLED', now(), now(), 0, :settledAt)
                        """)
                .param("id", id)
                .param("merchantId", merchantId)
                .param("currency", currency)
                .param("periodStart", Date.valueOf(periodStart))
                .param("periodEnd", Date.valueOf(periodEnd))
                .param("paidMinor", paidMinor)
                .param("settledAt", Timestamp.from(settledAt))
                .update();
        return id;
    }

    private Map<String, Object> monthly(String cookie, String month, String merchantId) {
        String url = MONTHLY + "?month=" + month + (merchantId == null ? "" : "&merchantId=" + merchantId);
        ResponseEntity<Map> response = rest.exchange(url, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value(), "月报查询应成功: " + url + " -> " + response.getBody());
        return response.getBody();
    }

    private static Map<String, Object> onlyBucket(Map<String, Object> view) {
        List<Map<String, Object>> totals = (List<Map<String, Object>>) view.get("totals");
        assertEquals(1, totals.size(), "只应有一个币种桶");
        return totals.get(0);
    }

    private static List<String> batchIds(Map<String, Object> view) {
        return ((List<Map<String, Object>>) view.get("events"))
                .stream().map(event -> (String) event.get("batchId")).toList();
    }
}
