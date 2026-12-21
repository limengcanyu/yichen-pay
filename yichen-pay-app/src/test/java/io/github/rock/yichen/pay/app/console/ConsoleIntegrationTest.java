package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.security.ApiKeyFilter;
import io.github.rock.yichen.pay.app.webhook.WebhookProperties;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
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

@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.console.admin.username=admin",
            "yichen.console.admin.password=admin-pass",
            "yichen.webhook.enabled=false",
            "yichen.webhook.alert-dead-threshold=1",
            "yichen.webhook.alert-interval-ms=3600000",
            "yichen.webhook.alert-initial-delay-ms=3600000",
            "yichen.refund.recovery-initial-delay-ms=3600000"
        })
@Testcontainers
class ConsoleIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final String MERCHANT_A = "MRC-A";
    private static final String MERCHANT_B = "MRC-B";
    private static final String PAYMENT_A = "PO-CONSOLE-A";
    private static final String PAYMENT_B = "PO-CONSOLE-B";
    private static final String REFUND_A = "RF-CONSOLE-A";
    private static final String REFUND_B = "RF-CONSOLE-B";
    private static final String BATCH_ID = "RB-CONSOLE-1";
    private static final String BATCH_ID_B = "RB-CONSOLE-2";
    private static final String OUTBOX_A = "EV-CONSOLE-A";
    private static final String OUTBOX_B = "EV-CONSOLE-B";
    private static final String OUTBOX_DEAD_A = "EV-CONSOLE-DEAD-A";
    private static final String OUTBOX_DEAD_B = "EV-CONSOLE-DEAD-B";
    private static final String OUTBOX_PENDING_B = "EV-CONSOLE-PENDING-B";
    private static final String OUTBOX_EXTRA_B = "EV-CONSOLE-EXTRA-B";
    private static final String PASSWORD = "merchant-pass";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private WebhookProperties webhookProperties;

    @BeforeEach
    void seed() {
        jdbc.sql("DELETE FROM channel_statement").update();
        jdbc.sql("DELETE FROM audit_log").update();
        jdbc.sql("DELETE FROM recon_rerun_log").update();
        jdbc.sql("DELETE FROM merchant_api_key").update();
        seedMerchant(MERCHANT_A, "a", "商户A");
        seedMerchant(MERCHANT_B, "b", "商户B");
        seedUser("USR-A", "userA", MERCHANT_A);
        seedUser("USR-B", "userB", MERCHANT_B);
        seedPayment(PAYMENT_A, MERCHANT_A, "MA-1");
        seedPayment(PAYMENT_B, MERCHANT_B, "MB-1");
        seedRefund(REFUND_A, PAYMENT_A);
        seedRefund(REFUND_B, PAYMENT_B);
        seedBatch();
        seedOutboxEvent(OUTBOX_A, MERCHANT_A);
        seedOutboxEvent(OUTBOX_B, MERCHANT_B);
        seedDeadOutboxEvent(OUTBOX_DEAD_A, MERCHANT_A);
        seedDeadOutboxEvent(OUTBOX_DEAD_B, MERCHANT_B);
        seedPendingOutboxEvent(OUTBOX_PENDING_B, MERCHANT_B);
        seedOutboxEvent(OUTBOX_EXTRA_B, MERCHANT_B);
    }

    @Test
    @DisplayName("未登录访问控制台接口返回 401")
    void rejectsAnonymousConsoleAccess() {
        ResponseEntity<String> response = rest.getForEntity("/api/console/payments", String.class);

        assertEquals(401, response.getStatusCode().value());
    }

    @Test
    @DisplayName("密码错误返回 401 且不建立会话")
    void rejectsWrongPassword() {
        Session session = attemptLogin("userA", "wrong-password");

        assertEquals(401, session.status());
    }

    @Test
    @DisplayName("登录成功返回用户角色与所属商户")
    void loginReturnsProfile() {
        Session session = attemptLogin("userA", PASSWORD);

        assertEquals(200, session.status());
        assertTrue(session.body().contains("MERCHANT_USER"));
        assertTrue(session.body().contains(MERCHANT_A));
    }

    @Test
    @DisplayName("商户用户只看到自己商户的支付单")
    void merchantSeesOnlyOwnPayments() {
        String cookie = login("userA", PASSWORD);

        ResponseEntity<String> response = get("/api/console/payments", cookie);

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains(PAYMENT_A));
        assertFalse(response.getBody().contains(PAYMENT_B));
    }

    @Test
    @DisplayName("商户用户查看他商户支付单返回 404，避免泄露存在性")
    void merchantCannotReadOtherMerchantPayment() {
        String cookie = login("userA", PASSWORD);

        ResponseEntity<String> response = get("/api/console/payments/" + PAYMENT_B, cookie);

        assertEquals(404, response.getStatusCode().value());
    }

    @Test
    @DisplayName("商户用户无权访问商户列表")
    void merchantCannotListMerchants() {
        String cookie = login("userA", PASSWORD);

        ResponseEntity<String> response = get("/api/console/merchants", cookie);

        assertEquals(403, response.getStatusCode().value());
    }

    @Test
    @DisplayName("平台管理员可见全部商户的支付单与商户列表")
    void platformAdminSeesEverything() {
        String cookie = login("admin", "admin-pass");

        ResponseEntity<String> payments = get("/api/console/payments", cookie);
        assertEquals(200, payments.getStatusCode().value());
        assertTrue(payments.getBody().contains(PAYMENT_A));
        assertTrue(payments.getBody().contains(PAYMENT_B));

        ResponseEntity<String> merchants = get("/api/console/merchants", cookie);
        assertEquals(200, merchants.getStatusCode().value());
        assertTrue(merchants.getBody().contains(MERCHANT_A));
        assertTrue(merchants.getBody().contains(MERCHANT_B));
    }

    @Test
    @DisplayName("退出登录后会话失效")
    void logoutInvalidatesSession() {
        Session session = attemptLogin("userA", PASSWORD);

        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        ResponseEntity<String> logout =
                rest.postForEntity("/api/console/auth/logout", new HttpEntity<>(null, headers), String.class);
        assertEquals(204, logout.getStatusCode().value());

        ResponseEntity<String> after = get("/api/console/payments", session.cookieHeader());
        assertEquals(401, after.getStatusCode().value());
    }

    @Test
    @DisplayName("平台管理员可开通商户并创建可登录的商户用户")
    void adminCanCreateMerchantAndUser() {
        Session admin = attemptLogin("admin", "admin-pass");
        assertEquals(200, admin.status());

        String code = "c" + UUID.randomUUID().toString().substring(0, 8);
        String username = "u" + UUID.randomUUID().toString().substring(0, 8);

        ResponseEntity<String> merchant =
                postJson("/api/console/merchants", "{\"code\":\"" + code + "\",\"name\":\"新商户\"}", admin);
        assertEquals(201, merchant.getStatusCode().value());
        String merchantId = jsonField(merchant.getBody(), "id");
        assertNotNull(merchantId);

        ResponseEntity<String> user = postJson(
                "/api/console/users",
                "{\"merchantId\":\"" + merchantId + "\",\"username\":\"" + username + "\",\"password\":\"pass-123\"}",
                admin);
        assertEquals(201, user.getStatusCode().value());

        Session login = attemptLogin(username, "pass-123");
        assertEquals(200, login.status());
        assertTrue(login.body().contains(merchantId));
    }

    @Test
    @DisplayName("商户用户不能创建用户")
    void merchantCannotCreateUsers() {
        Session userA = attemptLogin("userA", PASSWORD);

        ResponseEntity<String> response = postJson(
                "/api/console/users",
                "{\"merchantId\":\"" + MERCHANT_A + "\",\"username\":\"evil\",\"password\":\"pass\"}",
                userA);

        assertEquals(403, response.getStatusCode().value());
    }

    @Test
    @DisplayName("重复用户名返回 409")
    void duplicateUsernameRejected() {
        Session admin = attemptLogin("admin", "admin-pass");

        ResponseEntity<String> response = postJson(
                "/api/console/users",
                "{\"merchantId\":\"" + MERCHANT_A + "\",\"username\":\"userA\",\"password\":\"pass-123\"}",
                admin);

        assertEquals(409, response.getStatusCode().value());
    }

    @Test
    @DisplayName("商户用户只看到自己商户的退款单")
    void merchantSeesOnlyOwnRefunds() {
        Session userA = attemptLogin("userA", PASSWORD);

        ResponseEntity<String> response = get("/api/console/refunds", userA.cookieHeader());

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains(REFUND_A));
        assertFalse(response.getBody().contains(REFUND_B));
    }

    @Test
    @DisplayName("商户用户只看到本商户对账批次与明细")
    void reconciliationIsScopedToMerchant() {
        Session userA = attemptLogin("userA", PASSWORD);
        ResponseEntity<String> list = get("/api/console/reconciliation/batches", userA.cookieHeader());
        assertEquals(200, list.getStatusCode().value());
        assertTrue(list.getBody().contains(BATCH_ID));
        // 仅含商户 B 明细的批次不应出现
        assertFalse(list.getBody().contains(BATCH_ID_B));

        ResponseEntity<String> detailA = get("/api/console/reconciliation/batches/" + BATCH_ID, userA.cookieHeader());
        assertEquals(200, detailA.getStatusCode().value());
        assertTrue(detailA.getBody().contains("fake-" + PAYMENT_A));
        assertFalse(detailA.getBody().contains("fake-" + PAYMENT_B));

        ResponseEntity<String> otherBatch =
                get("/api/console/reconciliation/batches/" + BATCH_ID_B, userA.cookieHeader());
        assertEquals(404, otherBatch.getStatusCode().value());

        Session admin = attemptLogin("admin", "admin-pass");
        ResponseEntity<String> adminList = get("/api/console/reconciliation/batches", admin.cookieHeader());
        assertEquals(200, adminList.getStatusCode().value());
        assertTrue(adminList.getBody().contains(BATCH_ID));
        assertTrue(adminList.getBody().contains(BATCH_ID_B));
    }

    @Test
    @DisplayName("商户用户无权重跑批次或处理工单")
    void merchantCannotOperateReconciliation() {
        Session userA = attemptLogin("userA", PASSWORD);

        ResponseEntity<String> rerun =
                postJson("/api/console/reconciliation/batches/" + BATCH_ID + "/rerun", "", userA);
        assertEquals(403, rerun.getStatusCode().value());

        ResponseEntity<String> resolve =
                postJson("/api/console/reconciliation/tickets/RT-CONSOLE-B/resolve", "{\"remark\":\"越权处理\"}", userA);
        assertEquals(403, resolve.getStatusCode().value());

        // 重跑历史同为平台管理员视角（ADR 0080）
        ResponseEntity<String> logs =
                get("/api/console/reconciliation/rerun-logs?bizDate=2026-12-01", userA.cookieHeader());
        assertEquals(403, logs.getStatusCode().value());
    }

    @Test
    @DisplayName("平台管理员重跑批次后生成新批次并删除旧批次")
    void adminRerunsReconciliationBatch() {
        Session admin = attemptLogin("admin", "admin-pass");

        ResponseEntity<String> rerun =
                postJson("/api/console/reconciliation/batches/" + BATCH_ID + "/rerun", "", admin);
        assertEquals(200, rerun.getStatusCode().value());
        String newBatchId = jsonField(rerun.getBody(), "id");
        assertNotNull(newBatchId);
        assertFalse(BATCH_ID.equals(newBatchId));
        // 响应带重跑前后对比（ADR 0079），不是只有新批次摘要
        assertTrue(rerun.getBody().contains("\"comparison\""));
        assertTrue(rerun.getBody().contains("\"previousDiffCount\""));

        assertEquals(
                404,
                get("/api/console/reconciliation/batches/" + BATCH_ID, admin.cookieHeader())
                        .getStatusCode()
                        .value());
        assertEquals(
                200,
                get("/api/console/reconciliation/batches/" + newBatchId, admin.cookieHeader())
                        .getStatusCode()
                        .value());

        // 重跑留痕按业务日可查，操作人取登录用户名，两个批次号一旧一新（ADR 0080）
        ResponseEntity<String> logs =
                get("/api/console/reconciliation/rerun-logs?bizDate=2026-12-01", admin.cookieHeader());
        assertEquals(200, logs.getStatusCode().value());
        assertTrue(logs.getBody().contains("\"previousBatchId\":\"" + BATCH_ID + "\""));
        assertTrue(logs.getBody().contains("\"newBatchId\":\"" + newBatchId + "\""));
        assertTrue(logs.getBody().contains("\"operator\":\"admin\""));
    }

    @Test
    @DisplayName("未登录查重跑历史返回 401")
    void anonymousCannotReadRerunLogs() {
        assertEquals(
                401,
                get("/api/console/reconciliation/rerun-logs?bizDate=2026-12-01", null)
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("平台管理员处理工单，重复提交保持幂等")
    void adminResolvesTicketIdempotently() {
        Session admin = attemptLogin("admin", "admin-pass");
        String path = "/api/console/reconciliation/tickets/RT-CONSOLE-B/resolve";

        ResponseEntity<String> first = postJson(path, "{\"remark\":\"已核对渠道账单\"}", admin);
        assertEquals(200, first.getStatusCode().value());
        assertTrue(first.getBody().contains("\"status\":\"RESOLVED\""));
        assertTrue(first.getBody().contains("已核对渠道账单"));

        ResponseEntity<String> again = postJson(path, "{\"remark\":\"重复处理\"}", admin);
        assertEquals(200, again.getStatusCode().value());
        assertTrue(again.getBody().contains("已核对渠道账单"));
        assertFalse(again.getBody().contains("重复处理"));

        // 处置留痕（ADR 0081）：处理人与时间落在工单本体上，重复处理不会改写
        assertTrue(first.getBody().contains("\"resolvedBy\":\"admin\""));
        assertTrue(again.getBody().contains("\"resolvedBy\":\"admin\""));

        ResponseEntity<String> mine = get("/api/console/reconciliation/tickets?resolvedBy=admin", admin.cookieHeader());
        assertEquals(200, mine.getStatusCode().value());
        assertTrue(mine.getBody().contains("RT-CONSOLE-B"));
        assertTrue(mine.getBody().contains("\"resolvedBy\":\"admin\""));

        ResponseEntity<String> others =
                get("/api/console/reconciliation/tickets?resolvedBy=nobody", admin.cookieHeader());
        assertEquals(200, others.getStatusCode().value());
        assertFalse(others.getBody().contains("RT-CONSOLE-B"));
    }

    @Test
    @DisplayName("导出对账明细 CSV 按登录商户切片")
    void exportsReconciliationCsvScopedToMerchant() {
        Session userA = attemptLogin("userA", PASSWORD);
        String path = "/api/console/reconciliation/batches/" + BATCH_ID + "/items.csv";

        ResponseEntity<String> mine = get(path, userA.cookieHeader());
        assertEquals(200, mine.getStatusCode().value());
        assertNotNull(mine.getHeaders().getContentType());
        assertTrue(mine.getHeaders().getContentType().toString().startsWith("text/csv"));
        assertTrue(mine.getBody().contains("渠道交易号"));
        assertTrue(mine.getBody().contains("fake-" + PAYMENT_A));
        assertFalse(mine.getBody().contains("fake-" + PAYMENT_B));

        assertEquals(
                404,
                get("/api/console/reconciliation/batches/" + BATCH_ID_B + "/items.csv", userA.cookieHeader())
                        .getStatusCode()
                        .value());

        Session admin = attemptLogin("admin", "admin-pass");
        ResponseEntity<String> all = get(path, admin.cookieHeader());
        assertEquals(200, all.getStatusCode().value());
        assertTrue(all.getBody().contains("fake-" + PAYMENT_A));
        assertTrue(all.getBody().contains("fake-" + PAYMENT_B));
    }

    @Test
    @DisplayName("商户用户无权触发对账、查看或导入渠道流水")
    void merchantCannotOperateChannelStatements() {
        Session userA = attemptLogin("userA", PASSWORD);

        assertEquals(
                403,
                postJson("/api/console/reconciliation/batches?bizDate=2026-12-03", "", userA)
                        .getStatusCode()
                        .value());
        assertEquals(
                403,
                get("/api/console/reconciliation/statements?bizDate=2026-12-03", userA.cookieHeader())
                        .getStatusCode()
                        .value());
        assertEquals(
                403,
                postJson("/api/console/reconciliation/statements?provider=fake", "[]", userA)
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("平台管理员可触发对账并生成批次")
    void adminTriggersReconciliation() {
        Session admin = attemptLogin("admin", "admin-pass");

        ResponseEntity<String> response = postJson("/api/console/reconciliation/batches?bizDate=2026-12-03", "", admin);
        assertEquals(200, response.getStatusCode().value());
        String batchId = jsonField(response.getBody(), "id");
        assertNotNull(batchId);

        ResponseEntity<String> detail = get("/api/console/reconciliation/batches/" + batchId, admin.cookieHeader());
        assertEquals(200, detail.getStatusCode().value());
        assertTrue(detail.getBody().contains("2026-12-03"));
    }

    @Test
    @DisplayName("平台管理员可查询并幂等导入渠道流水")
    void adminListsAndImportsChannelStatements() {
        Session admin = attemptLogin("admin", "admin-pass");
        seedChannelStatement("fake", "PAYMENT", "stmt-smoke-1", "2026-12-05T02:00:00Z");

        ResponseEntity<String> list =
                get("/api/console/reconciliation/statements?bizDate=2026-12-05&provider=fake", admin.cookieHeader());
        assertEquals(200, list.getStatusCode().value());
        assertTrue(list.getBody().contains("stmt-smoke-1"));

        String body = "[{\"kind\":\"PAYMENT\",\"bizNo\":\"stmt-import-1\",\"amountMinor\":1200,"
                + "\"currency\":\"CNY\",\"status\":\"SUCCEEDED\",\"occurredAt\":\"2026-12-05T03:00:00Z\"}]";
        ResponseEntity<String> first = postJson("/api/console/reconciliation/statements?provider=fake", body, admin);
        assertEquals(200, first.getStatusCode().value());
        assertTrue(first.getBody().contains("\"imported\":1"));

        ResponseEntity<String> again = postJson("/api/console/reconciliation/statements?provider=fake", body, admin);
        assertEquals(200, again.getStatusCode().value());
        assertTrue(again.getBody().contains("\"imported\":0"));
        assertTrue(again.getBody().contains("\"skipped\":1"));
    }

    @Test
    @DisplayName("商户用户无权查看审计日志")
    void merchantCannotViewAuditLogs() {
        Session userA = attemptLogin("userA", PASSWORD);

        assertEquals(
                403,
                get("/api/console/audit-logs", userA.cookieHeader())
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("管理员重跑与处理工单会写入审计日志并可按动作过滤")
    void adminOperationsAreAudited() {
        Session admin = attemptLogin("admin", "admin-pass");

        ResponseEntity<String> rerun =
                postJson("/api/console/reconciliation/batches/" + BATCH_ID + "/rerun", "", admin);
        assertEquals(200, rerun.getStatusCode().value());
        ResponseEntity<String> resolve =
                postJson("/api/console/reconciliation/tickets/RT-CONSOLE-B/resolve", "{\"remark\":\"审计验收\"}", admin);
        assertEquals(200, resolve.getStatusCode().value());

        ResponseEntity<String> logs = get("/api/console/audit-logs?action=RECON_BATCH_RERUN", admin.cookieHeader());
        assertEquals(200, logs.getStatusCode().value());
        assertTrue(logs.getBody().contains("RECON_BATCH_RERUN"));
        assertTrue(logs.getBody().contains(BATCH_ID));
        assertTrue(logs.getBody().contains("admin"));
        // 审计 detail 记下四组计数，事后能复核这次重跑收敛了多少
        assertTrue(logs.getBody().contains("closed="));
        assertTrue(logs.getBody().contains("unchanged="));

        ResponseEntity<String> ticketLogs =
                get("/api/console/audit-logs?action=RECON_TICKET_RESOLVE", admin.cookieHeader());
        assertEquals(200, ticketLogs.getStatusCode().value());
        assertTrue(ticketLogs.getBody().contains("RT-CONSOLE-B"));
        assertTrue(ticketLogs.getBody().contains("审计验收"));
    }

    @Test
    @DisplayName("商户用户只看到本商户 Webhook 投递记录")
    void webhookDeliveriesAreScopedToMerchant() {
        Session userA = attemptLogin("userA", PASSWORD);
        ResponseEntity<String> mine = get("/api/console/webhook/deliveries", userA.cookieHeader());
        assertEquals(200, mine.getStatusCode().value());
        assertTrue(mine.getBody().contains(OUTBOX_A));
        assertFalse(mine.getBody().contains(OUTBOX_B));

        Session admin = attemptLogin("admin", "admin-pass");
        ResponseEntity<String> all = get("/api/console/webhook/deliveries", admin.cookieHeader());
        assertEquals(200, all.getStatusCode().value());
        assertTrue(all.getBody().contains(OUTBOX_A));
        assertTrue(all.getBody().contains(OUTBOX_B));
    }

    @Test
    @DisplayName("投递概览按登录商户统计状态与最老待投递时间")
    void webhookDeliverySummaryIsScopedToMerchant() {
        Session userA = attemptLogin("userA", PASSWORD);
        ResponseEntity<String> mine = get("/api/console/webhook/deliveries/summary", userA.cookieHeader());
        assertEquals(200, mine.getStatusCode().value());
        assertTrue(mine.getBody().contains("\"pending\":0"));
        assertTrue(mine.getBody().contains("\"sent\":1"));
        assertTrue(mine.getBody().contains("\"dead\":1"));
        assertTrue(mine.getBody().contains("\"oldestPendingCreatedAt\":null"));
        assertTrue(mine.getBody().contains("\"alerting\":true"));

        Session admin = attemptLogin("admin", "admin-pass");
        ResponseEntity<String> all = get("/api/console/webhook/deliveries/summary", admin.cookieHeader());
        assertEquals(200, all.getStatusCode().value());
        assertTrue(all.getBody().contains("\"pending\":1"));
        assertTrue(all.getBody().contains("\"sent\":3"));
        assertTrue(all.getBody().contains("\"dead\":2"));
        assertFalse(all.getBody().contains("\"oldestPendingCreatedAt\":null"));
        assertTrue(all.getBody().contains("\"alerting\":true"));
    }

    @Test
    @DisplayName("积压告警阈值关闭时概览不再提示")
    void webhookDeliverySummaryAlertingDisabledByThreshold() {
        long pendingThreshold = webhookProperties.getAlertPendingSeconds();
        long deadThreshold = webhookProperties.getAlertDeadThreshold();
        webhookProperties.setAlertPendingSeconds(0);
        webhookProperties.setAlertDeadThreshold(0);
        try {
            Session userA = attemptLogin("userA", PASSWORD);
            ResponseEntity<String> mine = get("/api/console/webhook/deliveries/summary", userA.cookieHeader());

            assertEquals(200, mine.getStatusCode().value());
            assertTrue(mine.getBody().contains("\"alerting\":false"));
        } finally {
            webhookProperties.setAlertPendingSeconds(pendingThreshold);
            webhookProperties.setAlertDeadThreshold(deadThreshold);
        }
    }

    @Test
    @DisplayName("平台管理员可重试 DEAD 投递，重试后回到待投递并清零次数")
    void adminRetriesDeadWebhookDelivery() {
        Session admin = attemptLogin("admin", "admin-pass");
        String path = "/api/console/webhook/deliveries/" + OUTBOX_DEAD_A + "/retry";

        ResponseEntity<String> retried = postJson(path, "", admin);
        assertEquals(204, retried.getStatusCode().value());
        assertEquals("PENDING", outboxStatus(OUTBOX_DEAD_A));
        assertEquals(0, outboxAttempts(OUTBOX_DEAD_A));

        // 重置后不再是 DEAD，重复重试按 400 处理
        ResponseEntity<String> again = postJson(path, "", admin);
        assertEquals(400, again.getStatusCode().value());

        ResponseEntity<String> logs =
                get("/api/console/audit-logs?action=WEBHOOK_DELIVERY_RETRY", admin.cookieHeader());
        assertEquals(200, logs.getStatusCode().value());
        assertTrue(logs.getBody().contains(OUTBOX_DEAD_A));
    }

    @Test
    @DisplayName("商户只能重试本商户 DEAD 投递，越权按不存在处理")
    void merchantRetriesOnlyOwnDeadWebhookDelivery() {
        Session userA = attemptLogin("userA", PASSWORD);

        ResponseEntity<String> other =
                postJson("/api/console/webhook/deliveries/" + OUTBOX_DEAD_B + "/retry", "", userA);
        assertEquals(404, other.getStatusCode().value());
        assertEquals("DEAD", outboxStatus(OUTBOX_DEAD_B));

        ResponseEntity<String> mine =
                postJson("/api/console/webhook/deliveries/" + OUTBOX_DEAD_A + "/retry", "", userA);
        assertEquals(204, mine.getStatusCode().value());
        assertEquals("PENDING", outboxStatus(OUTBOX_DEAD_A));
    }

    @Test
    @DisplayName("平台管理员可配置商户 Webhook，secret 不回显且商户无权访问")
    void adminConfiguresWebhookWithoutEchoingSecret() {
        Session admin = attemptLogin("admin", "admin-pass");
        String path = "/api/console/merchants/" + MERCHANT_A + "/webhook";

        ResponseEntity<String> created = putJson(
                path,
                "{\"endpoint\":\"https://example.com/hook\",\"secret\":\"whsec_console\",\"enabled\":true}",
                admin);
        assertEquals(200, created.getStatusCode().value());
        assertTrue(created.getBody().contains("https://example.com/hook"));
        assertTrue(created.getBody().contains("\"secretConfigured\":true"));
        assertFalse(created.getBody().contains("whsec_console"));

        // 更新时密钥留空，沿用已保存的密钥
        ResponseEntity<String> updated =
                putJson(path, "{\"endpoint\":\"https://example.com/hook2\",\"enabled\":true}", admin);
        assertEquals(200, updated.getStatusCode().value());
        String stored = jdbc.sql(
                        """
                        SELECT secret FROM merchant_webhook_config WHERE merchant_id = :merchantId
                        """)
                .param("merchantId", MERCHANT_A)
                .query(String.class)
                .single();
        assertEquals("whsec_console", stored);

        Session userA = attemptLogin("userA", PASSWORD);
        ResponseEntity<String> forbidden = get(path, userA.cookieHeader());
        assertEquals(403, forbidden.getStatusCode().value());
    }

    @Test
    @DisplayName("首次配置缺少签名密钥返回 400")
    void webhookConfigRequiresSecretOnFirstSave() {
        Session admin = attemptLogin("admin", "admin-pass");

        ResponseEntity<String> response = putJson(
                "/api/console/merchants/" + MERCHANT_B + "/webhook",
                "{\"endpoint\":\"https://example.com/hook\",\"enabled\":true}",
                admin);

        assertEquals(400, response.getStatusCode().value());
    }

    @Test
    @DisplayName("商户用户不能停用或恢复商户")
    void merchantCannotUpdateMerchantStatus() {
        Session userA = attemptLogin("userA", PASSWORD);

        ResponseEntity<String> response =
                postJson("/api/console/merchants/" + MERCHANT_A + "/status", "{\"status\":\"SUSPENDED\"}", userA);

        assertEquals(403, response.getStatusCode().value());
    }

    @Test
    @DisplayName("平台管理员配置商户独立配额、清除回退全局并写入审计")
    void adminUpdatesMerchantQuota() {
        Session admin = attemptLogin("admin", "admin-pass");
        String code = "q" + UUID.randomUUID().toString().substring(0, 8);
        ResponseEntity<String> created =
                postJson("/api/console/merchants", "{\"code\":\"" + code + "\",\"name\":\"配额商户\"}", admin);
        assertEquals(201, created.getStatusCode().value());
        String merchantId = jsonField(created.getBody(), "id");

        ResponseEntity<String> updated =
                postJson("/api/console/merchants/" + merchantId + "/quota", "{\"rateLimitPerMinute\":120}", admin);
        assertEquals(200, updated.getStatusCode().value());
        assertTrue(updated.getBody().contains("\"rateLimitPerMinute\":120"));

        ResponseEntity<String> merchants = get("/api/console/merchants", admin.cookieHeader());
        assertEquals(200, merchants.getStatusCode().value());
        assertTrue(merchants.getBody().contains("\"rateLimitPerMinute\":120"));

        ResponseEntity<String> cleared =
                postJson("/api/console/merchants/" + merchantId + "/quota", "{\"rateLimitPerMinute\":0}", admin);
        assertEquals(200, cleared.getStatusCode().value());
        assertTrue(cleared.getBody().contains("\"rateLimitPerMinute\":null"));

        ResponseEntity<String> logs = get("/api/console/audit-logs?action=MERCHANT_QUOTA_UPDATE", admin.cookieHeader());
        assertEquals(200, logs.getStatusCode().value());
        assertTrue(logs.getBody().contains(merchantId));
    }

    @Test
    @DisplayName("商户用户不能配置商户配额")
    void merchantCannotUpdateMerchantQuota() {
        Session userA = attemptLogin("userA", PASSWORD);

        ResponseEntity<String> response =
                postJson("/api/console/merchants/" + MERCHANT_A + "/quota", "{\"rateLimitPerMinute\":120}", userA);

        assertEquals(403, response.getStatusCode().value());
    }

    @Test
    @DisplayName("商户配额为负数返回 400")
    void negativeMerchantQuotaRejected() {
        Session admin = attemptLogin("admin", "admin-pass");

        ResponseEntity<String> response =
                postJson("/api/console/merchants/" + MERCHANT_A + "/quota", "{\"rateLimitPerMinute\":-1}", admin);

        assertEquals(400, response.getStatusCode().value());
    }

    @Test
    @DisplayName("管理员停用商户后其密钥被拒，恢复后可用并写入审计")
    void adminSuspendsMerchantAndKeyIsRejected() {
        Session admin = attemptLogin("admin", "admin-pass");
        ResponseEntity<String> created =
                postJson("/api/console/merchants/" + MERCHANT_A + "/api-keys", "{\"name\":\"停用验证\"}", admin);
        assertEquals(201, created.getStatusCode().value());
        String apiKey = jsonField(created.getBody(), "key");
        assertEquals(404, openApiWithKey(apiKey).getStatusCode().value());

        ResponseEntity<String> suspended =
                postJson("/api/console/merchants/" + MERCHANT_A + "/status", "{\"status\":\"SUSPENDED\"}", admin);
        assertEquals(200, suspended.getStatusCode().value());
        assertTrue(suspended.getBody().contains("SUSPENDED"));

        ResponseEntity<String> rejected = openApiWithKey(apiKey);
        assertEquals(403, rejected.getStatusCode().value());
        assertTrue(rejected.getBody().contains("商户已停用"));

        ResponseEntity<String> resumed =
                postJson("/api/console/merchants/" + MERCHANT_A + "/status", "{\"status\":\"ACTIVE\"}", admin);
        assertEquals(200, resumed.getStatusCode().value());
        assertEquals(404, openApiWithKey(apiKey).getStatusCode().value());

        ResponseEntity<String> logs =
                get("/api/console/audit-logs?action=MERCHANT_STATUS_UPDATE", admin.cookieHeader());
        assertEquals(200, logs.getStatusCode().value());
        assertTrue(logs.getBody().contains(MERCHANT_A));
    }

    @Test
    @DisplayName("轮换密钥后旧密钥失效，新密钥可用并写入审计")
    void adminRotatesApiKey() {
        Session admin = attemptLogin("admin", "admin-pass");
        ResponseEntity<String> created =
                postJson("/api/console/merchants/" + MERCHANT_B + "/api-keys", "{\"name\":\"轮换源\"}", admin);
        assertEquals(201, created.getStatusCode().value());
        String oldId = jsonField(created.getBody(), "id");
        String oldKey = jsonField(created.getBody(), "key");
        assertEquals(404, openApiWithKey(oldKey).getStatusCode().value());

        ResponseEntity<String> rotated = postJson("/api/console/api-keys/" + oldId + "/rotate", "", admin);
        assertEquals(200, rotated.getStatusCode().value());
        String newId = jsonField(rotated.getBody(), "id");
        String newKey = jsonField(rotated.getBody(), "key");
        assertNotNull(newId);
        assertNotNull(newKey);
        assertNotEquals(oldId, newId);
        assertNotEquals(oldKey, newKey);
        assertEquals(401, openApiWithKey(oldKey).getStatusCode().value());
        assertEquals(404, openApiWithKey(newKey).getStatusCode().value());

        ResponseEntity<String> logs = get("/api/console/audit-logs?action=API_KEY_ROTATE", admin.cookieHeader());
        assertEquals(200, logs.getStatusCode().value());
        assertTrue(logs.getBody().contains(oldId));

        assertEquals(
                400,
                postJson("/api/console/api-keys/" + oldId + "/rotate", "", admin)
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("签发密钥支持过期时间，过去时间返回 400")
    void createApiKeyValidatesExpiry() {
        Session admin = attemptLogin("admin", "admin-pass");
        String path = "/api/console/merchants/" + MERCHANT_A + "/api-keys";

        ResponseEntity<String> rejected =
                postJson(path, "{\"name\":\"过去\",\"expiresAt\":\"2020-01-01T00:00:00Z\"}", admin);
        assertEquals(400, rejected.getStatusCode().value());

        ResponseEntity<String> created =
                postJson(path, "{\"name\":\"临时\",\"expiresAt\":\"2099-01-01T00:00:00Z\"}", admin);
        assertEquals(201, created.getStatusCode().value());
        assertTrue(created.getBody().contains("2099-01-01T00:00:00Z"));

        ResponseEntity<String> list = get(path, admin.cookieHeader());
        assertEquals(200, list.getStatusCode().value());
        assertTrue(list.getBody().contains("2099-01-01T00:00:00Z"));
    }

    @Test
    @DisplayName("商户用户只看到本商户密钥")
    void merchantSeesOnlyOwnApiKeys() {
        Session admin = attemptLogin("admin", "admin-pass");
        assertEquals(
                201,
                postJson("/api/console/merchants/" + MERCHANT_A + "/api-keys", "{\"name\":\"A 密钥\"}", admin)
                        .getStatusCode()
                        .value());
        assertEquals(
                201,
                postJson("/api/console/merchants/" + MERCHANT_B + "/api-keys", "{\"name\":\"B 密钥\"}", admin)
                        .getStatusCode()
                        .value());

        Session userA = attemptLogin("userA", PASSWORD);
        ResponseEntity<String> mine = get("/api/console/api-keys", userA.cookieHeader());
        assertEquals(200, mine.getStatusCode().value());
        assertTrue(mine.getBody().contains("A 密钥"));
        assertFalse(mine.getBody().contains("B 密钥"));
        assertTrue(mine.getBody().contains(MERCHANT_A));
        assertFalse(mine.getBody().contains(MERCHANT_B));

        // 平台管理员没有商户归属，需按商户查询
        assertEquals(
                403,
                get("/api/console/api-keys", admin.cookieHeader())
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("商户用户可轮换与吊销本商户密钥并写入审计")
    void merchantManagesOwnApiKey() {
        Session admin = attemptLogin("admin", "admin-pass");
        ResponseEntity<String> created =
                postJson("/api/console/merchants/" + MERCHANT_A + "/api-keys", "{\"name\":\"自助轮换\"}", admin);
        assertEquals(201, created.getStatusCode().value());
        String keyId = jsonField(created.getBody(), "id");
        String oldKey = jsonField(created.getBody(), "key");
        assertEquals(404, openApiWithKey(oldKey).getStatusCode().value());

        Session userA = attemptLogin("userA", PASSWORD);
        ResponseEntity<String> rotated = postJson("/api/console/api-keys/" + keyId + "/rotate", "", userA);
        assertEquals(200, rotated.getStatusCode().value());
        String newId = jsonField(rotated.getBody(), "id");
        String newKey = jsonField(rotated.getBody(), "key");
        assertNotNull(newKey);
        assertEquals(401, openApiWithKey(oldKey).getStatusCode().value());
        assertEquals(404, openApiWithKey(newKey).getStatusCode().value());

        assertEquals(
                204,
                postJson("/api/console/api-keys/" + newId + "/revoke", "", userA)
                        .getStatusCode()
                        .value());
        assertEquals(401, openApiWithKey(newKey).getStatusCode().value());

        ResponseEntity<String> logs = get("/api/console/audit-logs?action=API_KEY_ROTATE", admin.cookieHeader());
        assertEquals(200, logs.getStatusCode().value());
        assertTrue(logs.getBody().contains("userA"));
        assertTrue(logs.getBody().contains(keyId));
    }

    @Test
    @DisplayName("商户用户不能操作他商户密钥，越权按不存在处理")
    void merchantCannotTouchOtherMerchantKeys() {
        Session admin = attemptLogin("admin", "admin-pass");
        ResponseEntity<String> created =
                postJson("/api/console/merchants/" + MERCHANT_B + "/api-keys", "{\"name\":\"B 密钥\"}", admin);
        String keyId = jsonField(created.getBody(), "id");
        String otherKey = jsonField(created.getBody(), "key");

        Session userA = attemptLogin("userA", PASSWORD);
        assertEquals(
                404,
                postJson("/api/console/api-keys/" + keyId + "/rotate", "", userA)
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                postJson("/api/console/api-keys/" + keyId + "/revoke", "", userA)
                        .getStatusCode()
                        .value());
        // 越权请求未生效，他商户密钥仍可用
        assertEquals(404, openApiWithKey(otherKey).getStatusCode().value());
    }

    private String login(String username, String password) {
        Session session = attemptLogin(username, password);
        assertEquals(200, session.status(), "登录失败: " + session.body());
        assertNotNull(session.cookieHeader());
        return session.cookieHeader();
    }

    private Session attemptLogin(String username, String password) {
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
        return new Session(
                response.getStatusCode().value(), response.getBody(), cookieHeader(cookies), cookies.get("XSRF-TOKEN"));
    }

    private ResponseEntity<String> get(String path, String cookie) {
        HttpHeaders headers = new HttpHeaders();
        if (cookie != null && !cookie.isBlank()) {
            headers.add(HttpHeaders.COOKIE, cookie);
        }
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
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

    private void seedUser(String id, String username, String merchantId) {
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", id)
                .param("merchantId", merchantId)
                .param("username", username)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    private void seedPayment(String id, String merchantId, String merchantOrderNo) {
        jdbc.sql(
                        """
                        INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,
                                                   amount_minor, currency, status, provider, channel_trade_no,
                                                   refunded_minor, created_at, updated_at)
                        VALUES (:id, :merchantId, :merchantOrderNo, :idem, 1000, 'CNY', 'SUCCEEDED', 'fake',
                                :channelTradeNo, 0, now(), now())
                        ON CONFLICT DO NOTHING
                        """)
                .param("id", id)
                .param("merchantId", merchantId)
                .param("merchantOrderNo", merchantOrderNo)
                .param("idem", "idem-" + id)
                .param("channelTradeNo", "fake-" + id)
                .update();
    }

    private void seedOutboxEvent(String id, String merchantId) {
        jdbc.sql(
                        """
                        INSERT INTO outbox_event (id, aggregate_type, aggregate_id, event_type, merchant_id,
                                                  payload_json, status, attempts, next_attempt_at,
                                                  created_at, sent_at)
                        VALUES (:id, 'PAYMENT', :id, 'payment.succeeded', :merchantId, '{}', 'SENT', 1,
                                now(), now(), now())
                        ON CONFLICT (id) DO NOTHING
                        """)
                .param("id", id)
                .param("merchantId", merchantId)
                .update();
    }

    private void seedDeadOutboxEvent(String id, String merchantId) {
        jdbc.sql(
                        """
                        INSERT INTO outbox_event (id, aggregate_type, aggregate_id, event_type, merchant_id,
                                                  payload_json, status, attempts, next_attempt_at,
                                                  created_at, last_error)
                        VALUES (:id, 'PAYMENT', :id, 'payment.succeeded', :merchantId, '{}', 'DEAD', 5,
                                now(), now(), 'HTTP 500')
                        ON CONFLICT (id) DO UPDATE
                        SET status = 'DEAD', attempts = 5, last_error = 'HTTP 500', claimed_at = NULL
                        """)
                .param("id", id)
                .param("merchantId", merchantId)
                .update();
    }

    private void seedPendingOutboxEvent(String id, String merchantId) {
        jdbc.sql(
                        """
                        INSERT INTO outbox_event (id, aggregate_type, aggregate_id, event_type, merchant_id,
                                                  payload_json, status, attempts, next_attempt_at, created_at)
                        VALUES (:id, 'PAYMENT', :id, 'payment.succeeded', :merchantId, '{}', 'PENDING', 0,
                                now(), now() - interval '2 hours')
                        ON CONFLICT (id) DO UPDATE
                        SET status = 'PENDING', attempts = 0, next_attempt_at = now(), claimed_at = NULL
                        """)
                .param("id", id)
                .param("merchantId", merchantId)
                .update();
    }

    private String outboxStatus(String id) {
        return jdbc.sql("SELECT status FROM outbox_event WHERE id = :id")
                .param("id", id)
                .query(String.class)
                .single();
    }

    private int outboxAttempts(String id) {
        return jdbc.sql("SELECT attempts FROM outbox_event WHERE id = :id")
                .param("id", id)
                .query(Integer.class)
                .single();
    }

    private ResponseEntity<String> postJson(String path, String body, Session session) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        return rest.postForEntity(path, new HttpEntity<>(body, headers), String.class);
    }

    private ResponseEntity<String> putJson(String path, String body, Session session) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        return rest.exchange(path, HttpMethod.PUT, new HttpEntity<>(body, headers), String.class);
    }

    /** 开放 API 调用：支付单不存在返回 404 说明鉴权已通过，用于验证密钥可用性。 */
    private ResponseEntity<String> openApiWithKey(String apiKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(ApiKeyFilter.HEADER_NAME, apiKey);
        return rest.exchange("/api/payments/PO-missing", HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    private void seedRefund(String id, String paymentOrderId) {
        jdbc.sql(
                        """
                        INSERT INTO refund_order (id, payment_order_id, idempotency_key, amount_minor, currency,
                                                  status, channel_refund_no, created_at, updated_at)
                        VALUES (:id, :paymentOrderId, :idem, 500, 'CNY', 'SUCCEEDED', :channelRefundNo,
                                now(), now())
                        ON CONFLICT DO NOTHING
                        """)
                .param("id", id)
                .param("paymentOrderId", paymentOrderId)
                .param("idem", "idem-" + id)
                .param("channelRefundNo", "fake-" + id)
                .update();
    }

    private void seedChannelStatement(String provider, String kind, String bizNo, String occurredAt) {
        jdbc.sql(
                        """
                        INSERT INTO channel_statement (provider, kind, biz_no, amount_minor, currency,
                                                       status, occurred_at)
                        VALUES (:provider, :kind, :bizNo, 1000, 'CNY', 'SUCCEEDED', :occurredAt)
                        ON CONFLICT (provider, kind, biz_no) DO NOTHING
                        """)
                .param("provider", provider)
                .param("kind", kind)
                .param("bizNo", bizNo)
                .param("occurredAt", Timestamp.from(Instant.parse(occurredAt)))
                .update();
    }

    private void seedBatch() {
        jdbc.sql("DELETE FROM recon_diff_ticket").update();
        jdbc.sql("DELETE FROM recon_item").update();
        jdbc.sql("DELETE FROM recon_batch").update();
        insertBatch(BATCH_ID, "2026-12-01", 2, 1, 1);
        insertBatch(BATCH_ID_B, "2026-12-02", 1, 0, 1);
        insertItem(BATCH_ID, "PAYMENT", "fake-" + PAYMENT_A, MERCHANT_A, "MATCHED");
        insertItem(BATCH_ID, "PAYMENT", "fake-" + PAYMENT_B, MERCHANT_B, "LOCAL_ONLY");
        long itemId = insertItem(BATCH_ID_B, "REFUND", "fake-" + REFUND_B, MERCHANT_B, "LOCAL_ONLY");
        jdbc.sql(
                        """
                        INSERT INTO recon_diff_ticket (id, batch_id, recon_item_id, diff_type, status,
                                                       created_at, updated_at)
                        VALUES (:id, :batchId, :itemId, 'LOCAL_ONLY', 'OPEN', now(), now())
                        """)
                .param("id", "RT-CONSOLE-B")
                .param("batchId", BATCH_ID_B)
                .param("itemId", itemId)
                .update();
    }

    private void insertBatch(String id, String bizDate, int total, int matched, int diff) {
        jdbc.sql(
                        """
                        INSERT INTO recon_batch (id, biz_date, provider, status, total_count, matched_count,
                                                 diff_count, created_at, completed_at)
                        VALUES (:id, :bizDate, 'fake', 'COMPLETED', :total, :matched, :diff, now(), now())
                        ON CONFLICT DO NOTHING
                        """)
                .param("id", id)
                .param("bizDate", java.sql.Date.valueOf(bizDate))
                .param("total", total)
                .param("matched", matched)
                .param("diff", diff)
                .update();
    }

    private long insertItem(String batchId, String kind, String bizNo, String merchantId, String diffType) {
        return jdbc.sql(
                        """
                        INSERT INTO recon_item (batch_id, kind, biz_no, merchant_id, local_amount_minor,
                                                channel_amount_minor, local_status, channel_status,
                                                currency, diff_type, created_at)
                        VALUES (:batchId, :kind, :bizNo, :merchantId, 1000, NULL, 'SUCCEEDED', NULL,
                                'CNY', :diffType, now())
                        RETURNING id
                        """)
                .param("batchId", batchId)
                .param("kind", kind)
                .param("bizNo", bizNo)
                .param("merchantId", merchantId)
                .param("diffType", diffType)
                .query(Long.class)
                .single();
    }

    private static void collectCookies(ResponseEntity<?> response, Map<String, String> cookies) {
        List<String> setCookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        if (setCookies == null) {
            return;
        }
        for (String setCookie : setCookies) {
            String pair = setCookie.split(";", 2)[0];
            int separator = pair.indexOf('=');
            if (separator > 0) {
                cookies.put(pair.substring(0, separator), pair.substring(separator + 1));
            }
        }
    }

    private static String cookieHeader(Map<String, String> cookies) {
        return cookies.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining("; "));
    }

    private static String jsonField(String body, String field) {
        if (body == null) {
            return null;
        }
        Matcher matcher =
                Pattern.compile("\"" + field + "\"\\s*:\\s*\"([^\"]*)\"").matcher(body);
        return matcher.find() ? matcher.group(1) : null;
    }

    private record Session(int status, String body, String cookieHeader, String csrfToken) {}
}
