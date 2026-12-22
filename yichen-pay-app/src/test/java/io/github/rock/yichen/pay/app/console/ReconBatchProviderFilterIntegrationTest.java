package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 批次按渠道过滤（ADR 0082）：{@code provider} 是等值可选条件，与 {@code bizDate} 相乘才能钉死单一批次
 * （{@code (biz_date, provider)} 是唯一键）；管理员与商户视角都要生效，total 一并按过滤后算。
 *
 * <p>直接插 {@code recon_batch} / {@code recon_item}：本用例只验证查询条件，真实对账路径由
 * {@code ReconciliationIntegrationTest} 覆盖。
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
@Testcontainers
class ReconBatchProviderFilterIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String MERCHANT_ID = "MRC-RECON-PROVIDER";
    private static final String OTHER_MERCHANT_ID = "MRC-RECON-PROVIDER-OTHER";
    private static final String MERCHANT_USER = "reconProviderUser";
    private static final String PASSWORD = "pass-123";
    private static final String ENDPOINT = "/api/console/reconciliation/batches";

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void seed() {
        jdbc.sql("DELETE FROM recon_diff_ticket").update();
        jdbc.sql("DELETE FROM recon_item").update();
        jdbc.sql("DELETE FROM recon_batch").update();
        seedMerchant(MERCHANT_ID, "recon-provider", "渠道过滤商户");
        seedMerchant(OTHER_MERCHANT_ID, "recon-provider-other", "渠道过滤他商户");
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-RECON-PROVIDER")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("管理员按渠道过滤：只返回该渠道，bizDate 与 provider 相乘钉死单批，total 一起走")
    @SuppressWarnings("unchecked")
    void filtersByProviderForAdmin() {
        LocalDate day1 = LocalDate.now(ZONE).minusDays(2);
        LocalDate day2 = day1.plusDays(1);
        String fakeDay1 = insertBatch(day1, "fake");
        insertItem(fakeDay1, MERCHANT_ID, "MATCHED");
        String stripeDay1 = insertBatch(day1, "stripe");
        insertItem(stripeDay1, MERCHANT_ID, "AMOUNT_MISMATCH");
        String fakeDay2 = insertBatch(day2, "fake");
        insertItem(fakeDay2, MERCHANT_ID, "MATCHED");

        Session admin = login("admin", "admin-pass");

        Map<String, Object> all = getJson(ENDPOINT, admin.cookieHeader());
        assertEquals(3, num(all.get("total")), "不传 provider 时保持全量");

        Map<String, Object> stripe = getJson(ENDPOINT + "?provider=stripe", admin.cookieHeader());
        assertEquals(1, num(stripe.get("total")), "total 必须跟着渠道走，否则分页会多出空页");
        List<Map<String, Object>> items = (List<Map<String, Object>>) stripe.get("items");
        assertEquals(1, items.size());
        assertEquals(stripeDay1, items.get(0).get("id"));
        assertEquals("stripe", items.get(0).get("provider"));

        Map<String, Object> fake = getJson(ENDPOINT + "?provider=fake", admin.cookieHeader());
        assertEquals(2, num(fake.get("total")), "跨天的同渠道批次都命中");

        // 唯一键相乘：同一天的两个渠道各返回一批，谁也不带谁
        Map<String, Object> both = getJson(ENDPOINT + "?bizDate=" + day1 + "&provider=fake", admin.cookieHeader());
        assertEquals(1, num(both.get("total")));
        assertEquals(
                fakeDay1, ((List<Map<String, Object>>) both.get("items")).get(0).get("id"));

        // 越界分页仍按过滤后的 total 算
        Map<String, Object> beyond = getJson(ENDPOINT + "?provider=stripe&page=1", admin.cookieHeader());
        assertEquals(1, num(beyond.get("total")));
        assertTrue(((List<Map<String, Object>>) beyond.get("items")).isEmpty());
    }

    @Test
    @DisplayName("未知渠道返回 0 条而不是 400，空白 provider 等价于不筛")
    @SuppressWarnings("unchecked")
    void unknownProviderReturnsEmpty() {
        LocalDate day = LocalDate.now(ZONE).minusDays(1);
        insertItem(insertBatch(day, "fake"), MERCHANT_ID, "MATCHED");

        Session admin = login("admin", "admin-pass");

        Map<String, Object> unknown = getJson(ENDPOINT + "?provider=paypal", admin.cookieHeader());
        assertEquals(0, num(unknown.get("total")), "渠道是数据不是枚举：筛错就是 0 条");
        assertTrue(((List<Map<String, Object>>) unknown.get("items")).isEmpty());

        Map<String, Object> blank = getJson(ENDPOINT + "?provider=", admin.cookieHeader());
        assertEquals(1, num(blank.get("total")), "空白串要当没传，不能变成 provider = ''");

        Map<String, Object> upper = getJson(ENDPOINT + "?provider=FAKE", admin.cookieHeader());
        assertEquals(0, num(upper.get("total")), "大小写敏感，与库里的取值口径一致，不做归一化");
    }

    @Test
    @DisplayName("商户视角按渠道过滤：没本商户明细的渠道批次不可见")
    @SuppressWarnings("unchecked")
    void filtersByProviderForMerchant() {
        LocalDate day = LocalDate.now(ZONE).minusDays(1);
        String fake = insertBatch(day, "fake");
        insertItem(fake, MERCHANT_ID, "MATCHED");
        insertItem(fake, OTHER_MERCHANT_ID, "LOCAL_ONLY");
        String stripe = insertBatch(day, "stripe");
        insertItem(stripe, OTHER_MERCHANT_ID, "MATCHED");

        Session merchant = login(MERCHANT_USER, PASSWORD);

        Map<String, Object> own = getJson(ENDPOINT + "?provider=fake", merchant.cookieHeader());
        assertEquals(1, num(own.get("total")));
        List<Map<String, Object>> items = (List<Map<String, Object>>) own.get("items");
        assertEquals(1, items.size());
        assertEquals(fake, items.get(0).get("id"));
        assertEquals(1, num(items.get(0).get("totalCount")), "商户视角只数本商户明细");
        assertEquals(0, num(items.get(0).get("diffCount")), "别人那笔差异不能算进本商户");

        Map<String, Object> other = getJson(ENDPOINT + "?provider=stripe", merchant.cookieHeader());
        assertEquals(0, num(other.get("total")), "该渠道批次里没有本商户明细");
        assertTrue(((List<Map<String, Object>>) other.get("items")).isEmpty());

        Session admin = login("admin", "admin-pass");
        assertEquals(
                1,
                num(getJson(ENDPOINT + "?provider=stripe", admin.cookieHeader()).get("total")));
    }

    @Test
    @DisplayName("未登录按渠道过滤返回 401")
    void rejectsAnonymous() {
        assertEquals(401, get(ENDPOINT + "?provider=fake", null).getStatusCode().value());
    }

    private String insertBatch(LocalDate bizDate, String provider) {
        String id = "RB-" + UUID.randomUUID();
        jdbc.sql(
                        """
                        INSERT INTO recon_batch (id, biz_date, provider, status, total_count, matched_count,
                                                 diff_count, created_at, completed_at)
                        VALUES (:id, :bizDate, :provider, 'COMPLETED', 0, 0, 0, :createdAt, :createdAt)
                        """)
                .param("id", id)
                .param("bizDate", bizDate)
                .param("provider", provider)
                .param(
                        "createdAt",
                        Timestamp.from(bizDate.atTime(1, 30).atZone(ZONE).toInstant()))
                .update();
        return id;
    }

    private void insertItem(String batchId, String merchantId, String diffType) {
        jdbc.sql(
                        """
                        INSERT INTO recon_item (batch_id, kind, biz_no, local_amount_minor,
                                                channel_amount_minor, local_status, channel_status, currency,
                                                diff_type, created_at, merchant_id)
                        VALUES (:batchId, 'PAYMENT', :bizNo, 1000, 1000, 'SUCCEEDED', 'SUCCEEDED', 'CNY',
                                :diffType, now(), :merchantId)
                        """)
                .param("batchId", batchId)
                .param("bizNo", "PO-" + UUID.randomUUID())
                .param("diffType", diffType)
                .param("merchantId", merchantId)
                .update();
    }

    private void seedMerchant(String id, String code, String name) {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", id)
                .param("code", code)
                .param("name", name)
                .update();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getJson(String path, String cookie) {
        ResponseEntity<Map> response =
                rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value(), "读取批次列表应成功");
        assertNotNull(response.getBody(), "批次列表响应体不能为空");
        return response.getBody();
    }

    private ResponseEntity<String> get(String path, String cookie) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), String.class);
    }

    private static HttpHeaders headers(String cookie) {
        HttpHeaders headers = new HttpHeaders();
        if (cookie != null && !cookie.isBlank()) {
            headers.add(HttpHeaders.COOKIE, cookie);
        }
        return headers;
    }

    private static long num(Object value) {
        return ((Number) value).longValue();
    }

    private Session login(String username, String password) {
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
        assertTrue(response.getStatusCode().is2xxSuccessful(), "登录应成功");
        return new Session(cookieHeader(cookies));
    }

    private static void collectCookies(ResponseEntity<?> response, Map<String, String> cookies) {
        List<String> setCookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        if (setCookies == null) {
            return;
        }
        for (String setCookie : setCookies) {
            String pair = setCookie.split(";", 2)[0];
            int idx = pair.indexOf('=');
            if (idx > 0) {
                cookies.put(pair.substring(0, idx), pair.substring(idx + 1));
            }
        }
    }

    private static String cookieHeader(Map<String, String> cookies) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : cookies.entrySet()) {
            if (!sb.isEmpty()) {
                sb.append("; ");
            }
            sb.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return sb.toString();
    }

    private static String jsonField(String body, String field) {
        if (body == null) {
            return null;
        }
        String needle = "\"" + field + "\":";
        int idx = body.indexOf(needle);
        if (idx < 0) {
            return null;
        }
        int start = idx + needle.length();
        if (body.charAt(start) == '"') {
            int end = body.indexOf('"', start + 1);
            return body.substring(start + 1, end);
        }
        int end = start;
        while (end < body.length() && ",}".indexOf(body.charAt(end)) < 0) {
            end++;
        }
        return body.substring(start, end).trim();
    }

    private record Session(String cookieHeader) {}
}
