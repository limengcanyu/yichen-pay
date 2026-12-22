package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * 已出账但期间还有未闭合对账差异（ADR 0098）：挂在账本一致性巡检里，不再新开一个入口。
 *
 * <p>出账闸门只管出账那一刻，之后补跑对账、渠道流水晚到冒出来的差异没人会提，钱却已经在商户手里。
 * 这里验证三件事：该报的要报而且带上条数与类型、处理过的不再报、已经冲红的不再报。</p>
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
class SettlementDiffAuditIntegrationTest extends SettlementDiffGateSupport {

    private static final String INTEGRITY = "/api/console/billing/ledger-integrity?limit=200";

    @Test
    @DisplayName("出账后才冒出的差异会被巡检报出来，带上条数与类型")
    void reportsSettledBatchWithOpenDiffs() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        String batchId = confirmBatch(cookie, "MRC-DEFAULT", "CNY");
        // 先干净地出账：闸门只看出账那一刻，差异是之后才出现的
        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/settle", "")
                        .getStatusCode()
                        .value());
        seedTicket("MRC-DEFAULT", "CNY", TODAY, "LOCAL_ONLY", "OPEN");
        seedTicket("MRC-DEFAULT", "CNY", TODAY, "AMOUNT_MISMATCH", "OPEN");

        List<Map<String, Object>> matched = findings(cookie, batchId);
        assertEquals(1, matched.size(), "同一批次只报一条，不按差异条数放大: " + matched);
        Map<String, Object> finding = matched.get(0);
        assertEquals("SETTLED_WITH_DIFFS", finding.get("issue"));
        assertEquals("SETTLEMENT", finding.get("orderType"));
        assertEquals(10_000L, ((Number) finding.get("expectedAmountMinor")).longValue(), "应记金额是出账净额");
        assertEquals(10_000L, ((Number) finding.get("actualAmountMinor")).longValue(), "凭证本身是对的");
        String detail = String.valueOf(finding.get("detail"));
        assertTrue(detail.contains("2 条未闭合差异"), "要写清差几条: " + detail);
        assertTrue(detail.contains("LOCAL_ONLY") && detail.contains("AMOUNT_MISMATCH"), "要点出差异类型: " + detail);
    }

    @Test
    @DisplayName("差异处理完就不再报：RESOLVED 是人工判断过已解释清楚")
    void stopsReportingOnceResolved() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        String batchId = confirmBatch(cookie, "MRC-DEFAULT", "CNY");
        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/settle", "")
                        .getStatusCode()
                        .value());
        String ticketId = seedTicket("MRC-DEFAULT", "CNY", TODAY, "LOCAL_ONLY", "OPEN");
        assertEquals(1, findings(cookie, batchId).size());

        jdbc.sql("UPDATE recon_diff_ticket SET status = 'RESOLVED', resolved_at = now(), updated_at = now()"
                        + " WHERE id = :id")
                .param("id", ticketId)
                .update();

        assertEquals(0, findings(cookie, batchId).size(), "处理过的差异不该反复提醒");
    }

    @Test
    @DisplayName("冲红之后不再报：钱已经冲回来了，剩下的是账不是这笔出账")
    void stopsReportingAfterReversal() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        String batchId = confirmBatch(cookie, "MRC-DEFAULT", "CNY");
        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/settle", "")
                        .getStatusCode()
                        .value());
        seedTicket("MRC-DEFAULT", "CNY", TODAY, "LOCAL_ONLY", "OPEN");
        assertEquals(1, findings(cookie, batchId).size());

        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/reverse", "{\"reason\":\"期间内差异未闭合\"}")
                        .getStatusCode()
                        .value());

        assertEquals(0, findings(cookie, batchId).size(), "冲红就是为了修数，修完还挂着等于永远消不掉");
    }

    @Test
    @DisplayName("别的商户的差异不算在这一批头上")
    void ignoresOtherMerchantDiffs() {
        paidPayment(10_000);
        seedMerchant("MRC-OTHER", "别的商户");
        String cookie = loginAdmin();
        String batchId = confirmBatch(cookie, "MRC-DEFAULT", "CNY");
        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/settle", "")
                        .getStatusCode()
                        .value());
        seedTicket("MRC-OTHER", "CNY", TODAY, "LOCAL_ONLY", "OPEN");

        assertEquals(0, findings(cookie, batchId).size());
    }

    /** 巡检结果里筛出该批次的 {@code SETTLED_WITH_DIFFS}：其它链的 finding 与本次无关。 */
    private List<Map<String, Object>> findings(String cookie, String batchId) {
        ResponseEntity<Map> response =
                rest.exchange(INTEGRITY, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value(), "巡检接口应可读: " + response.getBody());
        List<Map<String, Object>> all =
                (List<Map<String, Object>>) response.getBody().get("findings");
        return all.stream()
                .filter(row -> batchId.equals(row.get("orderId")) && "SETTLED_WITH_DIFFS".equals(row.get("issue")))
                .toList();
    }
}
