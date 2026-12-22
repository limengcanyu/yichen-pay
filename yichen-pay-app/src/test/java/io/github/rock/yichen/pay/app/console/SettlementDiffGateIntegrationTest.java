package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.core.money.Money;
import java.sql.Date;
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

/**
 * 出账前的对账差异闸门（ADR 0097）。
 *
 * <p>重点是「该不该拦」的边界：同商户同币种同业务日区间内的 {@code OPEN} 工单要拦住，
 * 别的商户、别的期间、已经处理过的工单都不能拦——多拦一次运营就得去找人改库。
 * 另外两条防线也要一起验证：拦住时不能留下任何凭证，闸门状态要能在详情里先看到。</p>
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
class SettlementDiffGateIntegrationTest extends SettlementDiffGateSupport {

    @Test
    @DisplayName("期间内有 OPEN 差异时拒绝出账，批次留在 CONFIRMED 且不产生凭证")
    void blocksSettleWhileDiffOpen() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        String batchId = confirmBatch(cookie, "MRC-DEFAULT", "CNY");
        seedTicket("MRC-DEFAULT", "CNY", TODAY, "LOCAL_ONLY", "OPEN");

        ResponseEntity<Map> rejected = post(cookie, ENDPOINT + "/" + batchId + "/settle", "");
        assertEquals(409, rejected.getStatusCode().value(), "数没核干净不能划钱: " + rejected.getBody());
        String message = String.valueOf(rejected.getBody().get("message"));
        assertTrue(message.contains("对账差异未闭合"), "报文要说清是被差异拦的: " + message);
        assertTrue(message.contains("LOCAL_ONLY"), "报文要指出是哪类差异: " + message);

        assertEquals("CONFIRMED", batchStatus(cookie, batchId), "拒绝出账不能改状态");
        assertEquals(0, countEntry("JE-SETTLE-" + batchId), "拦住时绝不能留下结算凭证");
    }

    @Test
    @DisplayName("工单处理完之后可以出账")
    void allowsSettleAfterTicketResolved() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        String batchId = confirmBatch(cookie, "MRC-DEFAULT", "CNY");
        String ticketId = seedTicket("MRC-DEFAULT", "CNY", TODAY, "AMOUNT_MISMATCH", "OPEN");

        jdbc.sql(
                        """
                        UPDATE recon_diff_ticket SET status = 'RESOLVED', resolved_at = now(), updated_at = now()
                        WHERE id = :id
                        """)
                .param("id", ticketId)
                .update();

        ResponseEntity<Map> settled = post(cookie, ENDPOINT + "/" + batchId + "/settle", "");
        assertEquals(200, settled.getStatusCode().value(), "差异已解释清楚就该放行: " + settled.getBody());
        assertEquals("SETTLED", settled.getBody().get("status"));
        assertEquals(1, countEntry("JE-SETTLE-" + batchId));
    }

    @Test
    @DisplayName("别的商户、区间外的差异都不拦：闸门只对得上这一批的账")
    void ignoresOtherMerchantAndOutOfPeriod() {
        paidPayment(10_000);
        seedMerchant("MRC-OTHER", "别的商户");
        String cookie = loginAdmin();
        String batchId = confirmBatch(cookie, "MRC-DEFAULT", "CNY");

        // 同一天、同币种，但差异属于别的商户
        seedTicket("MRC-OTHER", "CNY", TODAY, "LOCAL_ONLY", "OPEN");
        // 同商户同币种，但发生在结算期间之外
        seedTicket("MRC-DEFAULT", "CNY", TODAY.minusDays(30), "CHANNEL_ONLY", "OPEN");

        ResponseEntity<Map> settled = post(cookie, ENDPOINT + "/" + batchId + "/settle", "");
        assertEquals(200, settled.getStatusCode().value(), "不相关的差异不该拦住这一批: " + settled.getBody());
        assertEquals("SETTLED", settled.getBody().get("status"));
    }

    @Test
    @DisplayName("详情里先给出闸门状态：条数、类型与是否硬拦")
    void exposesBlockersInDetail() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        String batchId = confirmBatch(cookie, "MRC-DEFAULT", "CNY");
        seedTicket("MRC-DEFAULT", "CNY", TODAY, "LOCAL_ONLY", "OPEN");
        seedTicket("MRC-DEFAULT", "CNY", TODAY, "AMOUNT_MISMATCH", "OPEN");

        ResponseEntity<Map> detail =
                rest.exchange(ENDPOINT + "/" + batchId, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, detail.getStatusCode().value());
        Map<String, Object> blockers = (Map<String, Object>) detail.getBody().get("blockers");
        assertEquals(2, ((Number) blockers.get("openDiffTickets")).intValue());
        assertEquals(List.of("AMOUNT_MISMATCH", "LOCAL_ONLY"), blockers.get("diffTypes"));
        assertEquals(Boolean.TRUE, blockers.get("enforced"));
    }
}

/**
 * 闸门降级为只告警（{@code yichen.settlement.require-clean-reconciliation=false}）：
 * 渠道侧长期挂账这类差异可能永远关不掉，硬拦会把人逼去改库。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.console.admin.username=admin",
            "yichen.console.admin.password=admin-pass",
            "yichen.settlement.require-clean-reconciliation=false"
        })
class SettlementDiffAdvisoryIntegrationTest extends SettlementDiffGateSupport {

    @Test
    @DisplayName("配成只告警时，有差异也放行出账，但详情里仍标出差异数")
    void advisoryModeAllowsSettle() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        String batchId = confirmBatch(cookie, "MRC-DEFAULT", "CNY");
        seedTicket("MRC-DEFAULT", "CNY", TODAY, "LOCAL_ONLY", "OPEN");

        ResponseEntity<Map> settled = post(cookie, ENDPOINT + "/" + batchId + "/settle", "");
        assertEquals(200, settled.getStatusCode().value(), "只告警模式下不该拦住: " + settled.getBody());
        assertEquals("SETTLED", settled.getBody().get("status"));

        ResponseEntity<Map> detail =
                rest.exchange(ENDPOINT + "/" + batchId, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        Map<String, Object> blockers = (Map<String, Object>) detail.getBody().get("blockers");
        assertEquals(1, ((Number) blockers.get("openDiffTickets")).intValue(), "放行也要看得见差异");
        assertEquals(Boolean.FALSE, blockers.get("enforced"));
    }
}

/** 两个上下文共用的夹具：结算批次与对账工单的造数、登录与请求辅助。 */
abstract class SettlementDiffGateSupport extends AbstractPostgresIntegrationTest {

    static final String ENDPOINT = "/api/console/settlements";

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /** 区间两侧各放宽一天：用例只关心「落在里面/外面」，不该被测试恰好在午夜跑而误判。 */
    static final LocalDate TODAY = LocalDate.now(ZONE);

    @Autowired
    TestRestTemplate rest;

    @Autowired
    PaymentApplicationService payments;

    @Autowired
    JdbcClient jdbc;

    String paidPayment(long amountMinor) {
        String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, unique("M"), Money.ofMinor(amountMinor, CNY), "差异闸门测试", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        return id;
    }

    /** 生成并确认一个区间覆盖今天的批次，返回批次号。 */
    String confirmBatch(String cookie, String merchantId, String currency) {
        String body = "{\"merchantId\":\"" + merchantId + "\",\"currency\":\"" + currency + "\",\"periodStart\":\""
                + TODAY.minusDays(1) + "\",\"periodEnd\":\"" + TODAY.plusDays(1) + "\"}";
        ResponseEntity<Map> created = post(cookie, ENDPOINT, body);
        assertEquals(201, created.getStatusCode().value(), "生成应成功: " + created.getBody());
        String batchId = (String) ((Map<String, Object>) created.getBody().get("batch")).get("id");
        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/confirm", "")
                        .getStatusCode()
                        .value());
        return batchId;
    }

    String batchStatus(String cookie, String batchId) {
        ResponseEntity<Map> detail =
                rest.exchange(ENDPOINT + "/" + batchId, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, detail.getStatusCode().value());
        return (String) ((Map<String, Object>) detail.getBody().get("batch")).get("status");
    }

    int countEntry(String entryNo) {
        return jdbc.sql("SELECT count(*) FROM journal_entry WHERE entry_no = :entryNo")
                .param("entryNo", entryNo)
                .query(Integer.class)
                .single();
    }

    /**
     * 造一张差异工单：批次 → 明细 → 工单三段都要有。
     *
     * <p>批次按业务日唯一，所以 provider 带上随机后缀；明细挂商户与币种，闸门就是靠这两列切片的。</p>
     */
    String seedTicket(String merchantId, String currency, LocalDate bizDate, String diffType, String status) {
        String batchId = unique("RCB");
        jdbc.sql(
                        """
                        INSERT INTO recon_batch (id, biz_date, provider, status, total_count, matched_count,
                                                 diff_count, created_at, completed_at)
                        VALUES (:id, :bizDate, :provider, 'COMPLETED', 1, 0, 1, now(), now())
                        """)
                .param("id", batchId)
                .param("bizDate", Date.valueOf(bizDate))
                .param("provider", unique("pv"))
                .update();
        Long itemId = jdbc.sql(
                        """
                        INSERT INTO recon_item (batch_id, kind, biz_no, local_amount_minor, currency, diff_type,
                                                created_at, merchant_id)
                        VALUES (:batchId, 'PAYMENT', :bizNo, 10_000, :currency, :diffType, now(), :merchantId)
                        RETURNING id
                        """)
                .param("batchId", batchId)
                .param("bizNo", unique("PO"))
                .param("currency", currency)
                .param("diffType", diffType)
                .param("merchantId", merchantId)
                .query(Long.class)
                .single();
        String ticketId = unique("TKT");
        jdbc.sql(
                        """
                        INSERT INTO recon_diff_ticket (id, batch_id, recon_item_id, diff_type, status,
                                                       created_at, updated_at)
                        VALUES (:id, :batchId, :itemId, :diffType, :status, now(), now())
                        """)
                .param("id", ticketId)
                .param("batchId", batchId)
                .param("itemId", itemId)
                .param("diffType", diffType)
                .param("status", status)
                .update();
        return ticketId;
    }

    void seedMerchant(String id, String name) {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        """)
                .param("id", id)
                .param("code", id.toLowerCase())
                .param("name", name)
                .update();
    }

    ResponseEntity<Map> post(String cookie, String path, String body) {
        HttpHeaders headers = headers(cookie);
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", csrfToken(cookie));
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    String loginAdmin() {
        return login("admin", "admin-pass");
    }

    String login(String username, String password) {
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
    static String csrfToken(String cookie) {
        for (String part : cookie.split("; ")) {
            if (part.startsWith("XSRF-TOKEN=")) {
                return part.substring("XSRF-TOKEN=".length());
            }
        }
        throw new IllegalStateException("登录响应里没有 XSRF-TOKEN: " + cookie);
    }

    static void collectCookies(ResponseEntity<?> response, Map<String, String> cookies) {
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

    static String cookieHeader(Map<String, String> cookies) {
        StringBuilder builder = new StringBuilder();
        cookies.forEach((name, value) -> {
            if (builder.length() > 0) {
                builder.append("; ");
            }
            builder.append(name).append('=').append(value);
        });
        return builder.toString();
    }

    static String jsonField(String body, String field) {
        String needle = "\"" + field + "\":\"";
        int start = body.indexOf(needle);
        if (start < 0) {
            return "";
        }
        int from = start + needle.length();
        return body.substring(from, body.indexOf('"', from));
    }

    static HttpHeaders headers(String cookie) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, cookie);
        return headers;
    }
}
