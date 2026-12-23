package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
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
 * 月度对账单批量打包（ADR 0102）：一个 zip = 一份索引 + 每单一 CSV，月末一次发给几十家商户。
 *
 * <p>用例盯五件事：包里每商户一份且索引与文件对得上、同商户同月有多份历史时只打最新一份、
 * 包内 CSV 与单份下载逐字节一致、商户用户只能打自己的、空集 404。</p>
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
class SettlementMonthStatementExportBundleIntegrationTest extends SettlementDiffGateSupport {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final YearMonth THIS_MONTH = YearMonth.now(ZONE);
    private static final String BUNDLE_ENDPOINT = ENDPOINT + "/monthly/statements/export.zip";
    private static final String GENERATE_ENDPOINT = ENDPOINT + "/monthly/statements";
    private static final String LIST_ENDPOINT = ENDPOINT + "/monthly/statements";
    private static final String PASSWORD = "merchant-pass";

    /** 本类专用币种：全量打包的用例要按币种切片，不能和别的测试类的 CNY/USD 数据混在一个包里。 */
    private static final String CURRENCY = "BND";

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("全量打包：一份索引 + 每商户一份 CSV，索引与包内文件名一一对应")
    void bundlesOneCsvPerMerchant() {
        String cookie = loginAdmin();
        String merchantA = unique("MRC-BUNDLE-A");
        String merchantB = unique("MRC-BUNDLE-B");
        seedMerchant(merchantA, "打包商户A");
        seedMerchant(merchantB, "打包商户B");
        String batchA = seedSettledBatch(merchantA, CURRENCY, TODAY.minusDays(5), TODAY.minusDays(4), 7_000);
        String batchB = seedSettledBatch(merchantB, CURRENCY, TODAY.minusDays(4), TODAY.minusDays(3), 3_000);
        String statementA = generatedId(generate(cookie, merchantA, CURRENCY));
        String statementB = generatedId(generate(cookie, merchantB, CURRENCY));

        ResponseEntity<byte[]> response =
                bundle(cookie, THIS_MONTH + "&currency=" + CURRENCY + "&merchantId=" + merchantA);
        assertEquals(200, response.getStatusCode().value());
        assertEquals("application/zip", String.valueOf(response.getHeaders().getContentType()));
        String disposition = String.valueOf(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION));
        assertTrue(
                disposition.contains("settlement-month-statements-" + THIS_MONTH + "-" + CURRENCY + ".zip"),
                "文件名带月份与币种，运营不会发错包: " + disposition);

        // 只装 A：索引一行、包内一份
        Map<String, byte[]> oneMerchant = unzip(response.getBody());
        assertEquals(2, oneMerchant.size(), "索引 + 一份对账单: " + oneMerchant.keySet());
        assertEquals(1, indexRows(oneMerchant).size(), "指定商户时索引只有一行");

        ResponseEntity<byte[]> all = bundle(cookie, THIS_MONTH + "&currency=" + CURRENCY);
        assertEquals(200, all.getStatusCode().value());
        Map<String, byte[]> bundle = unzip(all.getBody());
        assertTrue(bundle.containsKey("index.csv"), "索引必须打头: " + bundle.keySet());
        assertTrue(bundle.containsKey(statementA + "_" + merchantA + ".csv"), "包内文件名=单据号_商户号: " + bundle.keySet());
        assertTrue(bundle.containsKey(statementB + "_" + merchantB + ".csv"), "包内文件名=单据号_商户号: " + bundle.keySet());

        List<String> rows = indexRows(bundle);
        assertEquals(2, rows.size(), "两个商户各一行: " + rows);
        assertTrue(
                rows.stream()
                        .anyMatch(row -> row.startsWith(
                                statementA + "," + merchantA + "," + THIS_MONTH + "," + CURRENCY + ",7000,")),
                "索引带净额与份内文件名之外的全部对账要素: " + rows);
        assertTrue(
                rows.stream()
                        .allMatch(row ->
                                row.endsWith("_" + (row.startsWith(statementA) ? merchantA : merchantB) + ".csv")),
                "索引最后一列能被直接打开: " + rows);
        // 索引说几份，包里就该有几份
        assertEquals(bundle.size() - 1, rows.size(), "索引行数与包内单份数量必须相等");
        // 批次号不进索引（索引是清单不是明细），单份 CSV 里才有
        assertFalse(String.join("\n", rows).contains(batchA), "索引不该塞明细");
        assertFalse(String.join("\n", rows).contains(batchB), "索引不该塞明细");
    }

    @Test
    @DisplayName("同商户同月有多份历史：只打最新一份，包里不能出现同期的两个数字")
    void keepsOnlyLatestStatementPerMerchant() {
        String cookie = loginAdmin();
        String merchantId = unique("MRC-BUNDLE-HIST");
        seedMerchant(merchantId, "多版本商户");
        seedSettledBatch(merchantId, CURRENCY, TODAY.minusDays(5), TODAY.minusDays(4), 8_000);
        String toReverse = seedSettledBatch(merchantId, CURRENCY, TODAY.minusDays(3), TODAY.minusDays(2), 5_000);
        String firstId = generatedId(generate(cookie, merchantId, CURRENCY));

        // 冲红一笔 → 内容变了 → 再出一次会补一份新单，旧的按 ADR 0100 保持原样
        jdbc.sql(
                        """
                        UPDATE settlement_batch
                        SET status = 'REVERSED', settled_at = now(), reversed_at = now(),
                            journal_entry_no = :journalEntryNo, reversal_entry_no = :reversalEntryNo,
                            reversal_reason = '测试冲红', version = version + 1
                        WHERE id = :id
                        """)
                .param("journalEntryNo", "JE-SETTLE-" + toReverse)
                .param("reversalEntryNo", "JE-UNSETTLE-" + toReverse)
                .param("id", toReverse)
                .update();
        String secondId = generatedId(generate(cookie, merchantId, CURRENCY));
        assertNotEquals(firstId, secondId, "内容变了就该是一份新单");
        assertEquals(2, history(cookie, merchantId).size(), "列表里能看到两份历史，打包只取最新");

        Map<String, byte[]> bundle =
                unzip(bundle(cookie, THIS_MONTH + "&currency=" + CURRENCY + "&merchantId=" + merchantId)
                        .getBody());
        assertEquals(2, bundle.size(), "索引 + 最新一份: " + bundle.keySet());
        assertFalse(bundle.containsKey(firstId + "_" + merchantId + ".csv"), "历史版本不进包: " + bundle.keySet());
        assertTrue(bundle.containsKey(secondId + "_" + merchantId + ".csv"), "包里是补偿后的那份: " + bundle.keySet());
        List<String> rows = indexRows(bundle);
        assertEquals(1, rows.size(), "一个商户一行: " + rows);
        assertTrue(rows.get(0).contains("," + secondId + "_" + merchantId + ".csv"), rows.get(0));
    }

    @Test
    @DisplayName("包内单份 CSV 与单份下载逐字节一致：不存在两套序列化")
    void bundledCsvMatchesSingleExport() {
        String cookie = loginAdmin();
        String merchantId = unique("MRC-BUNDLE-SAME");
        seedMerchant(merchantId, "一致商户");
        seedSettledBatch(merchantId, CURRENCY, TODAY.minusDays(5), TODAY.minusDays(4), 6_500);
        String statementId = generatedId(generate(cookie, merchantId, CURRENCY));

        ResponseEntity<byte[]> single = rest.exchange(
                "/api/console/month-statements/" + statementId + "/export.csv",
                HttpMethod.GET,
                new HttpEntity<>(headers(cookie)),
                byte[].class);
        assertEquals(200, single.getStatusCode().value());
        Map<String, byte[]> bundle =
                unzip(bundle(cookie, THIS_MONTH + "&currency=" + CURRENCY + "&merchantId=" + merchantId)
                        .getBody());
        byte[] inBundle = bundle.get(statementId + "_" + merchantId + ".csv");
        assertTrue(inBundle != null, "包里缺少该份文件: " + bundle.keySet());
        assertEquals(
                new String(single.getBody(), StandardCharsets.UTF_8),
                new String(inBundle, StandardCharsets.UTF_8),
                "单份下载与包里的那份必须一字不差");
    }

    @Test
    @DisplayName("商户用户只能打自己的：传别人的商户号无效，未登录 401")
    void merchantUserOnlyGetsOwnStatements() {
        String cookie = loginAdmin();
        String merchantA = unique("MRC-BUNDLE-MINE");
        String merchantB = unique("MRC-BUNDLE-OTHER");
        seedMerchant(merchantA, "我的商户");
        seedMerchant(merchantB, "别人商户");
        seedSettledBatch(merchantA, CURRENCY, TODAY.minusDays(5), TODAY.minusDays(4), 4_000);
        seedSettledBatch(merchantB, CURRENCY, TODAY.minusDays(5), TODAY.minusDays(4), 9_000);
        String statementA = generatedId(generate(cookie, merchantA, CURRENCY));
        generatedId(generate(cookie, merchantB, CURRENCY));

        String merchantCookie = loginMerchant(merchantA, unique("bundle"));
        // 越权参数被切片覆盖：拿到的是自己的包
        Map<String, byte[]> bundle =
                unzip(bundle(merchantCookie, THIS_MONTH + "&currency=" + CURRENCY + "&merchantId=" + merchantB)
                        .getBody());
        assertTrue(bundle.containsKey(statementA + "_" + merchantA + ".csv"), "自己的那份要在: " + bundle.keySet());
        assertEquals(2, bundle.size(), "包里不能混进别家: " + bundle.keySet());
        assertTrue(
                indexRows(bundle).stream().allMatch(row -> row.contains(merchantA)),
                "索引也不能出现别家商户: " + indexRows(bundle));

        ResponseEntity<String> anonymous = rest.exchange(
                BUNDLE_ENDPOINT + "?month=" + THIS_MONTH + "&currency=" + CURRENCY,
                HttpMethod.GET,
                new HttpEntity<>(new HttpHeaders()),
                String.class);
        assertEquals(401, anonymous.getStatusCode().value(), "对账单不能匿名打包下载");
    }

    @Test
    @DisplayName("空集 404、币种必填 400：不给人一个空包或混币包")
    void rejectsEmptyOrUnscopedRequests() {
        String cookie = loginAdmin();
        String merchantId = unique("MRC-BUNDLE-NONE");
        seedMerchant(merchantId, "无单据商户");

        assertEquals(
                404,
                bundle(cookie, THIS_MONTH + "&currency=" + CURRENCY + "&merchantId=" + merchantId)
                        .getStatusCode()
                        .value(),
                "没有单据要 404，不能给一个空 zip");
        assertEquals(400, bundle(cookie, THIS_MONTH.toString()).getStatusCode().value(), "币种必填");
    }

    private ResponseEntity<byte[]> bundle(String cookie, String query) {
        return rest.exchange(
                BUNDLE_ENDPOINT + "?month=" + query, HttpMethod.GET, new HttpEntity<>(headers(cookie)), byte[].class);
    }

    private ResponseEntity<Map> generate(String cookie, String merchantId, String currency) {
        String body = "{\"merchantId\":\"" + merchantId + "\",\"currency\":\"" + currency + "\",\"month\":\""
                + THIS_MONTH + "\"}";
        return post(cookie, GENERATE_ENDPOINT, body);
    }

    private String generatedId(ResponseEntity<Map> response) {
        assertEquals(201, response.getStatusCode().value(), "出单应成功: " + response.getBody());
        Map<String, Object> statement = (Map<String, Object>) response.getBody().get("statement");
        return (String) statement.get("id");
    }

    private List<Map<String, Object>> history(String cookie, String merchantId) {
        ResponseEntity<List> response = rest.exchange(
                LIST_ENDPOINT + "?merchantId=" + merchantId + "&month=" + THIS_MONTH + "&currency=" + CURRENCY,
                HttpMethod.GET,
                new HttpEntity<>(headers(cookie)),
                List.class);
        assertEquals(200, response.getStatusCode().value(), "历史查询应成功: " + response.getBody());
        return (List<Map<String, Object>>) response.getBody();
    }

    /** 索引正文：去掉 BOM 与表头，剩下的每行一个商户。 */
    private List<String> indexRows(Map<String, byte[]> bundle) {
        byte[] index = bundle.get("index.csv");
        assertTrue(index != null, "包里必须有 index.csv: " + bundle.keySet());
        String body = new String(index, StandardCharsets.UTF_8);
        assertTrue(body.startsWith("\uFEFF"), "索引也要带 BOM，运营双击就能看");
        List<String> lines = body.substring(1).lines().toList();
        assertEquals("单据号,商户号,月份,币种,净额(分),事件数,生成时间,文件名", lines.get(0), "索引表头即列口径");
        return lines.subList(1, lines.size());
    }

    /** 读 zip：条目名 → 内容，保持包内顺序（索引先放，解压第一眼就是「这一包是什么」）。 */
    private Map<String, byte[]> unzip(byte[] body) {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(body), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries.put(entry.getName(), zip.readAllBytes());
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException("解包失败", e);
        }
        assertFalse(entries.isEmpty(), "包不能是空的");
        return entries;
    }

    /** 直接落一条已出账批次：对账单只读这些列，走完整支付链会引入与用例无关的前置条件。 */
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
