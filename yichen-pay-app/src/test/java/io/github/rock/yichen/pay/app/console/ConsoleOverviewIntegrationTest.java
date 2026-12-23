package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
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

/**
 * 运营总览（ADR 0077）：六个区块一次返回，「今日」按对账时区的半开区间算，金额只累加成功单据；
 * 商户用户按本商户切片，未登录 401。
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
class ConsoleOverviewIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String MERCHANT_A = "MRC-OVW-A";
    private static final String MERCHANT_B = "MRC-OVW-B";
    private static final String USER_A = "ovwUserA";
    private static final String PASSWORD = "pass-123";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    /** 同一类内共享容器与上下文，每个用例只看自己造的数据。 */
    @BeforeEach
    void reset() {
        jdbc.sql("DELETE FROM refund_order").update();
        jdbc.sql("DELETE FROM payment_order").update();
        jdbc.sql("DELETE FROM journal_line").update();
        jdbc.sql("DELETE FROM journal_entry").update();
        jdbc.sql("DELETE FROM outbox_event").update();
        jdbc.sql("DELETE FROM audit_log").update();
        jdbc.sql("DELETE FROM recon_diff_ticket").update();
        jdbc.sql("DELETE FROM recon_item").update();
        jdbc.sql("DELETE FROM recon_batch").update();
        jdbc.sql("DELETE FROM invoice").update();
        jdbc.sql("DELETE FROM subscription_payment_method").update();
        jdbc.sql("DELETE FROM subscription").update();
        seedMerchant(MERCHANT_A, "ovw-a", "总览甲商户");
        seedMerchant(MERCHANT_B, "ovw-b", "总览乙商户");
        seedUser(USER_A, MERCHANT_A);
    }

    @Test
    @DisplayName("今日支付与退款按业务日半开区间统计，金额只累加成功，昨日不计")
    @SuppressWarnings("unchecked")
    void summarizesTodayExcludingYesterday() {
        insertPayment("PO-A1", MERCHANT_A, "SUCCEEDED", 1000L, Instant.now());
        insertPayment("PO-A2", MERCHANT_A, "FAILED", 500L, Instant.now());
        insertPayment("PO-B1", MERCHANT_B, "SUCCEEDED", 2000L, Instant.now());
        // 支付中：计入笔数，但既不算成功也不算失败，不进金额
        insertPayment("PO-A3", MERCHANT_A, "PAYING", 700L, Instant.now());
        // 昨天的成功单：不属于今天
        insertPayment("PO-A0", MERCHANT_A, "SUCCEEDED", 999L, Instant.now().minus(1, ChronoUnit.DAYS));
        insertRefund("RE-A1", "PO-A1", "SUCCEEDED", 500L, Instant.now());
        insertRefund("RE-B1", "PO-B1", "FAILED", 300L, Instant.now());
        insertRefund("RE-A0", "PO-A0", "SUCCEEDED", 400L, Instant.now().minus(1, ChronoUnit.DAYS));

        Map<String, Object> body = getJson(login("admin", "admin-pass").cookieHeader());

        Map<String, Object> payments = (Map<String, Object>) body.get("payments");
        assertEquals(4, num(payments.get("total")), "今日四笔：成功两笔、失败一笔、支付中一笔");
        assertEquals(2, num(payments.get("succeeded")));
        assertEquals(1, num(payments.get("failed")));
        assertEquals(3000, num(payments.get("succeededAmountMinor")), "金额只算成功，支付中与失败不进");
        assertNotNull(body.get("bizDate"));

        Map<String, Object> refunds = (Map<String, Object>) body.get("refunds");
        assertEquals(2, num(refunds.get("total")), "退款按退款单自己的创建时间，昨天的成功退款不算");
        assertEquals(1, num(refunds.get("succeeded")));
        assertEquals(1, num(refunds.get("failed")));
        assertEquals(500, num(refunds.get("succeededAmountMinor")));
    }

    @Test
    @DisplayName("对账积压只数待处理工单，最老等待按创建时间给秒数；没有待处理给 null")
    @SuppressWarnings("unchecked")
    void countsOnlyOpenTickets() {
        String batch = insertBatch();
        insertTicket(batch, MERCHANT_A, "OPEN", Instant.now().minus(3, ChronoUnit.HOURS));
        insertTicket(batch, MERCHANT_A, "OPEN", Instant.now().minus(1, ChronoUnit.DAYS));
        insertTicket(batch, MERCHANT_A, "RESOLVED", Instant.now().minus(5, ChronoUnit.HOURS));

        Map<String, Object> recon = (Map<String, Object>)
                getJson(login("admin", "admin-pass").cookieHeader()).get("recon");
        assertEquals(2, num(recon.get("openTickets")), "已处理工单不计入积压");
        long oldest = num(recon.get("oldestOpenSeconds"));
        assertTrue(oldest >= 86400 - 10 && oldest <= 86400 + 120, "最老等待取最早那张，约 1 天，实际 " + oldest);

        jdbc.sql("UPDATE recon_diff_ticket SET status = 'RESOLVED'").update();
        Map<String, Object> empty = (Map<String, Object>)
                getJson(login("admin", "admin-pass").cookieHeader()).get("recon");
        assertEquals(0, num(empty.get("openTickets")));
        assertNull(empty.get("oldestOpenSeconds"), "没有待处理时最老等待是 null，不能是 0 秒");
    }

    @Test
    @DisplayName("Webhook 只给待投递与死信，扣款停滞与扣款尝试页同口径")
    @SuppressWarnings("unchecked")
    void aggregatesWebhookAndChargeStalls() {
        insertOutbox("OB-A1", MERCHANT_A, "PENDING");
        insertOutbox("OB-B1", MERCHANT_B, "PENDING");
        insertOutbox("OB-A2", MERCHANT_A, "DEAD");
        insertOutbox("OB-A3", MERCHANT_A, "SENT");

        // 一条 ACTIVE 订阅 + OPEN 账单 + 一次失败扣款 + 一张在卡：落「等待重试」，不算耗尽
        insertSubscription("SUB-OVW", MERCHANT_A, 19900L);
        insertInvoice("INV-OVW", "SUB-OVW", 19900L);
        insertPaymentMethod("PM-OVW", "SUB-OVW");
        insertFailedCharge("PO-CHG-1", MERCHANT_A, "INV-OVW", 19900L);

        Map<String, Object> body = getJson(login("admin", "admin-pass").cookieHeader());

        Map<String, Object> webhook = (Map<String, Object>) body.get("webhook");
        assertEquals(2, num(webhook.get("pending")), "SENT 不算积压");
        assertEquals(1, num(webhook.get("dead")));

        Map<String, Object> charge = (Map<String, Object>) body.get("charge");
        assertEquals(1, num(charge.get("stalledInvoices")), "一张账单只算一次");
        assertEquals(19900, num(charge.get("stalledAmountMinor")));
    }

    @Test
    @DisplayName("账本巡检给扫描条数，0 差异且 0 扫描时仍能看出没巡检")
    @SuppressWarnings("unchecked")
    void reportsLedgerFindingsWithScanCounts() {
        Map<String, Object> idle = (Map<String, Object>)
                getJson(login("admin", "admin-pass").cookieHeader()).get("ledger");
        assertEquals(0, num(idle.get("checkedPayments")), "没有单据时扫描数为 0");
        assertEquals(0, num(idle.get("findings")));

        // 成功支付与成功退款都没有对应凭证：两处差异，扫描数同时是 1 / 1
        insertPayment("PO-NOENTRY", MERCHANT_A, "SUCCEEDED", 1000L, Instant.now());
        insertRefund("RE-NOENTRY", "PO-NOENTRY", "SUCCEEDED", 300L, Instant.now());

        Map<String, Object> ledger = (Map<String, Object>)
                getJson(login("admin", "admin-pass").cookieHeader()).get("ledger");
        assertEquals(1, num(ledger.get("checkedPayments")));
        assertEquals(1, num(ledger.get("checkedRefunds")));
        assertEquals(2, num(ledger.get("findings")), "支付与退款各一处缺凭证");
    }

    @Test
    @DisplayName("三类悬置只数已超窗口的那部分，窗口内的不计（ADR 0115）")
    @SuppressWarnings("unchecked")
    void countsOnlyParkedBeyondWindows() {
        // 普通支付：超 7 天窗口 → 计入；安静 2 天但仍在窗口内、刚创建的两张都不计
        insertPayment("PO-PARKED", MERCHANT_A, "PAYING", 1000L, Instant.now().minus(10, ChronoUnit.DAYS));
        insertPayment("PO-IN-WINDOW", MERCHANT_A, "PAYING", 1000L, Instant.now().minus(2, ChronoUnit.DAYS));
        insertPayment("PO-FRESH", MERCHANT_A, "PAYING", 1000L, Instant.now());

        // 扣款未知：带账单关联、超 24 小时重放窗口 → 计入；一小时内刚失败的单不计
        // uk_payment_invoice_active 限制同一账单只有一张在途单，两张单各挂一张账单
        insertSubscription("SUB-PARK", MERCHANT_A, 5000L);
        insertInvoice("INV-PARK", "SUB-PARK", 5000L);
        insertInvoice("INV-PARK2", "SUB-PARK", 5000L);
        insertUnknownCharge(
                "PO-CHG-PARKED", MERCHANT_A, "INV-PARK", Instant.now().minus(2, ChronoUnit.DAYS));
        insertUnknownCharge(
                "PO-CHG-FRESH", MERCHANT_A, "INV-PARK2", Instant.now().minus(1, ChronoUnit.HOURS));

        // 退款卡单：发起超过处理超时 → 计入；刚发起的 PROCESSING 不计
        insertPayment("PO-REF-SRC", MERCHANT_A, "SUCCEEDED", 3000L, Instant.now());
        insertRefund("RE-STUCK", "PO-REF-SRC", "PROCESSING", 500L, Instant.now().minus(1, ChronoUnit.HOURS));
        insertRefund("RE-FRESH", "PO-REF-SRC", "PROCESSING", 500L, Instant.now());

        Map<String, Object> parked = (Map<String, Object>)
                getJson(login("admin", "admin-pass").cookieHeader()).get("parked");
        assertEquals(1, num(parked.get("payments")), "只有超 7 天窗口的那张普通支付计入");
        assertEquals(1, num(parked.get("charges")), "只有超 24 小时窗口的扣款未知单计入");
        assertEquals(1, num(parked.get("refunds")), "只有发起超过处理超时的退款计入");
    }

    @Test
    @DisplayName("人工介入按审计统计次数/单据数/仍未收敛，收敛后 stillStuck 归零，窗口外不计（ADR 0118）")
    @SuppressWarnings("unchecked")
    void countsManualActionsAndTheirEffect() {
        // 普通支付悬置：同一张单点了两次，仍是 PAYING → 未收敛
        insertPayment("PO-MAN-1", MERCHANT_A, "PAYING", 1000L, Instant.now().minus(2, ChronoUnit.DAYS));
        insertAudit("PAYMENT_RECOVER", "PO-MAN-1", MERCHANT_A, Instant.now().minus(1, ChronoUnit.HOURS));
        insertAudit("PAYMENT_RECOVER", "PO-MAN-1", MERCHANT_A, Instant.now().minus(30, ChronoUnit.MINUTES));
        // 窗口外的那次不算
        insertAudit("PAYMENT_RECOVER", "PO-MAN-1", MERCHANT_A, Instant.now().minus(30, ChronoUnit.HOURS));

        // 扣款未知：张账单关联的 PAYING 单，回查一次
        insertSubscription("SUB-MAN", MERCHANT_A, 5000L);
        insertInvoice("INV-MAN", "SUB-MAN", 5000L);
        insertUnknownCharge("PO-MAN-CHG", MERCHANT_A, "INV-MAN", Instant.now().minus(2, ChronoUnit.DAYS));
        insertAudit("CHARGE_RECOVER", "PO-MAN-CHG", MERCHANT_A, Instant.now().minus(10, ChronoUnit.MINUTES));

        // 退款卡单：重放一次，仍是 PROCESSING
        insertPayment("PO-MAN-REF", MERCHANT_A, "SUCCEEDED", 3000L, Instant.now());
        insertRefund("RE-MAN", "PO-MAN-REF", "PROCESSING", 500L, Instant.now().minus(2, ChronoUnit.HOURS));
        insertAudit("REFUND_REPLAY", "RE-MAN", MERCHANT_A, Instant.now().minus(5, ChronoUnit.MINUTES));

        Map<String, Object> actions = (Map<String, Object>)
                getJson(login("admin", "admin-pass").cookieHeader()).get("manualActions");

        Map<String, Object> payment = (Map<String, Object>) actions.get("paymentRecover");
        assertEquals(2, num(payment.get("attempts")), "窗口内两次，窗口外那次不算");
        assertEquals(1, num(payment.get("orders")), "同一张单点两次只算一张");
        assertEquals(1, num(payment.get("stillStuck")), "仍是 PAYING 就是没收敛");

        Map<String, Object> charge = (Map<String, Object>) actions.get("chargeRecover");
        assertEquals(1, num(charge.get("attempts")));
        assertEquals(1, num(charge.get("orders")));
        assertEquals(1, num(charge.get("stillStuck")));

        Map<String, Object> refund = (Map<String, Object>) actions.get("refundReplay");
        assertEquals(1, num(refund.get("attempts")));
        assertEquals(1, num(refund.get("stillStuck")));

        // 渠道回查成功后单据转终态：次数与单据数不变，未收敛归零
        jdbc.sql("UPDATE payment_order SET status = 'SUCCEEDED' WHERE id = 'PO-MAN-1'")
                .update();
        Map<String, Object> converged = (Map<String, Object>) ((Map<String, Object>)
                        getJson(login("admin", "admin-pass").cookieHeader()).get("manualActions"))
                .get("paymentRecover");
        assertEquals(2, num(converged.get("attempts")));
        assertEquals(0, num(converged.get("stillStuck")), "走出原状态就不再算未收敛");
    }

    @Test
    @DisplayName("人工介入沿单据归属切片，管理员代操作也算在商户头上（ADR 0118）")
    @SuppressWarnings("unchecked")
    void scopesManualActionsByOrderOwnership() {
        insertPayment("PO-MAN-MINE", MERCHANT_A, "PAYING", 1000L, Instant.now());
        insertPayment("PO-MAN-OTHER", MERCHANT_B, "PAYING", 2000L, Instant.now());
        // 管理员操作时审计里的 merchant_id 是空串，切片必须沿单据走
        insertAudit("PAYMENT_RECOVER", "PO-MAN-MINE", "", Instant.now().minus(1, ChronoUnit.MINUTES));
        insertAudit("PAYMENT_RECOVER", "PO-MAN-OTHER", "", Instant.now().minus(1, ChronoUnit.MINUTES));

        Map<String, Object> mine = (Map<String, Object>) ((Map<String, Object>)
                        getJson(login(USER_A, PASSWORD).cookieHeader()).get("manualActions"))
                .get("paymentRecover");
        assertEquals(1, num(mine.get("attempts")), "商户只看到自己那张");
        assertEquals(1, num(mine.get("stillStuck")));

        Map<String, Object> all = (Map<String, Object>) ((Map<String, Object>)
                        getJson(login("admin", "admin-pass").cookieHeader()).get("manualActions"))
                .get("paymentRecover");
        assertEquals(2, num(all.get("attempts")));
        assertEquals(2, num(all.get("orders")));
    }

    @Test
    @DisplayName("商户用户七个区块都只看到本商户，未登录 401")
    @SuppressWarnings("unchecked")
    void scopesToMerchantAndRejectsAnonymous() {
        insertPayment("PO-MINE", MERCHANT_A, "SUCCEEDED", 1000L, Instant.now());
        insertPayment("PO-OTHER", MERCHANT_B, "SUCCEEDED", 2000L, Instant.now());
        insertOutbox("OB-MINE", MERCHANT_A, "PENDING");
        insertOutbox("OB-OTHER", MERCHANT_B, "PENDING");
        String batch = insertBatch();
        insertTicket(batch, MERCHANT_A, "OPEN", Instant.now().minus(1, ChronoUnit.HOURS));
        insertTicket(batch, MERCHANT_B, "OPEN", Instant.now().minus(1, ChronoUnit.HOURS));
        // 悬置也按商户切片（ADR 0115）：各一张超窗口悬置单
        insertPayment("PO-PARK-MINE", MERCHANT_A, "PAYING", 700L, Instant.now().minus(10, ChronoUnit.DAYS));
        insertPayment("PO-PARK-OTHER", MERCHANT_B, "PAYING", 800L, Instant.now().minus(10, ChronoUnit.DAYS));

        Map<String, Object> scoped = getJson(login(USER_A, PASSWORD).cookieHeader());
        assertEquals(1000, num(((Map<String, Object>) scoped.get("payments")).get("succeededAmountMinor")));
        assertEquals(1, num(((Map<String, Object>) scoped.get("recon")).get("openTickets")));
        assertEquals(1, num(((Map<String, Object>) scoped.get("webhook")).get("pending")));
        assertEquals(1, num(((Map<String, Object>) scoped.get("parked")).get("payments")));

        Map<String, Object> platform = getJson(login("admin", "admin-pass").cookieHeader());
        assertEquals(3000, num(((Map<String, Object>) platform.get("payments")).get("succeededAmountMinor")));
        assertEquals(2, num(((Map<String, Object>) platform.get("recon")).get("openTickets")));
        assertEquals(2, num(((Map<String, Object>) platform.get("webhook")).get("pending")));
        assertEquals(2, num(((Map<String, Object>) platform.get("parked")).get("payments")));

        assertEquals(
                401,
                rest.exchange(
                                "/api/console/overview",
                                HttpMethod.GET,
                                new HttpEntity<>(new HttpHeaders()),
                                String.class)
                        .getStatusCode()
                        .value());
    }

    private void insertPayment(String id, String merchantId, String status, long amountMinor, Instant createdAt) {
        jdbc.sql(
                        """
                        INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,
                                                   amount_minor, currency, status, provider, channel_trade_no,
                                                   refunded_minor, created_at, updated_at)
                        VALUES (:id, :merchantId, :orderNo, :idem, :amount, 'CNY', :status, 'fake',
                                :channelNo, 0, :createdAt, :createdAt)
                        """)
                .param("id", id)
                .param("merchantId", merchantId)
                .param("orderNo", id + "-MO")
                .param("idem", id + "-IDEM")
                .param("amount", amountMinor)
                .param("status", status)
                .param("channelNo", "ch-" + id)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }

    private void insertRefund(String id, String paymentOrderId, String status, long amountMinor, Instant createdAt) {
        jdbc.sql(
                        """
                        INSERT INTO refund_order (id, payment_order_id, idempotency_key, amount_minor, currency,
                                                  status, channel_refund_no, created_at, updated_at)
                        VALUES (:id, :paymentOrderId, :idem, :amount, 'CNY', :status, :channelNo,
                                :createdAt, :createdAt)
                        """)
                .param("id", id)
                .param("paymentOrderId", paymentOrderId)
                .param("idem", id + "-IDEM")
                .param("amount", amountMinor)
                .param("status", status)
                .param("channelNo", "re-" + id)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }

    private void insertOutbox(String id, String merchantId, String status) {
        jdbc.sql(
                        """
                        INSERT INTO outbox_event (id, aggregate_type, aggregate_id, event_type, merchant_id,
                                                  payload_json, status, attempts, next_attempt_at, created_at)
                        VALUES (:id, 'PAYMENT', :id, 'payment.succeeded', :merchantId, '{}', :status, 0,
                                now(), now())
                        """)
                .param("id", id)
                .param("merchantId", merchantId)
                .param("status", status)
                .update();
    }

    private void insertSubscription(String id, String merchantId, long amountMinor) {
        Instant now = Instant.now();
        jdbc.sql(
                        """
                        INSERT INTO subscription (id, customer_id, plan_code, amount_minor, currency, status,
                                                  current_period_start, current_period_end, trial_end,
                                                  cancel_at_period_end, merchant_id, created_at, updated_at, version)
                        VALUES (:id, 'CUS-OVW', 'pro', :amount, 'CNY', 'ACTIVE', :periodStart, :periodEnd,
                                :trialEnd, false, :merchantId, :now, :now, 0)
                        """)
                .param("id", id)
                .param("amount", amountMinor)
                .param("periodStart", Timestamp.from(now.minus(10, ChronoUnit.DAYS)))
                .param("periodEnd", Timestamp.from(now.plus(20, ChronoUnit.DAYS)))
                .param("trialEnd", Timestamp.from(now.minus(20, ChronoUnit.DAYS)))
                .param("merchantId", merchantId)
                .param("now", Timestamp.from(now))
                .update();
    }

    private void insertInvoice(String id, String subscriptionId, long amountMinor) {
        Instant now = Instant.now();
        jdbc.sql(
                        """
                        INSERT INTO invoice (id, subscription_id, amount_minor, currency, status, period_start,
                                             period_end, due_at, issued_at, created_at, updated_at, version)
                        VALUES (:id, :subscriptionId, :amount, 'CNY', 'OPEN', :periodStart, :periodEnd,
                                :dueAt, :now, :now, :now, 0)
                        """)
                .param("id", id)
                .param("subscriptionId", subscriptionId)
                .param("amount", amountMinor)
                .param("periodStart", Timestamp.from(now.minus(10, ChronoUnit.DAYS)))
                .param("periodEnd", Timestamp.from(now.plus(20, ChronoUnit.DAYS)))
                .param("dueAt", Timestamp.from(now.minus(2, ChronoUnit.DAYS)))
                .param("now", Timestamp.from(now))
                .update();
    }

    private void insertPaymentMethod(String id, String subscriptionId) {
        jdbc.sql(
                        """
                        INSERT INTO subscription_payment_method (id, subscription_id, provider, token, brand,
                                                                 last4, exp_month, exp_year, status,
                                                                 created_at, updated_at)
                        VALUES (:id, :subscriptionId, 'fake', :token, 'visa', '4242', 12, 2030, 'ACTIVE',
                                now(), now())
                        """)
                .param("id", id)
                .param("subscriptionId", subscriptionId)
                .param("token", "ok_" + id)
                .update();
    }

    private void insertFailedCharge(String id, String merchantId, String invoiceId, long amountMinor) {
        jdbc.sql(
                        """
                        INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,
                                                   amount_minor, currency, status, provider, refunded_minor,
                                                   invoice_id, created_at, updated_at)
                        VALUES (:id, :merchantId, :orderNo, :idem, :amount, 'CNY', 'FAILED', 'fake', 0,
                                :invoiceId, now(), now())
                        """)
                .param("id", id)
                .param("merchantId", merchantId)
                .param("orderNo", id + "-MO")
                .param("idem", id + "-IDEM")
                .param("amount", amountMinor)
                .param("invoiceId", invoiceId)
                .update();
    }

    /** 扣款未知单（ADR 0115）：带账单关联、停在 `PAYING`，与 `ChargeUnknownResolveJob` 同一判定面。 */
    private void insertUnknownCharge(String id, String merchantId, String invoiceId, Instant updatedAt) {
        jdbc.sql(
                        """
                        INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,
                                                   amount_minor, currency, status, provider, refunded_minor,
                                                   invoice_id, created_at, updated_at)
                        VALUES (:id, :merchantId, :orderNo, :idem, :amount, 'CNY', 'PAYING', 'fake', 0,
                                :invoiceId, :at, :at)
                        """)
                .param("id", id)
                .param("merchantId", merchantId)
                .param("orderNo", id + "-MO")
                .param("idem", id + "-IDEM")
                .param("amount", 5000L)
                .param("invoiceId", invoiceId)
                .param("at", Timestamp.from(updatedAt))
                .update();
    }

    /** 一条控制台审计（ADR 0118 的统计来源）：只填统计要用的四列。 */
    private void insertAudit(String action, String targetId, String merchantId, Instant createdAt) {
        jdbc.sql(
                        """
                        INSERT INTO audit_log (actor, action, target_type, target_id, merchant_id, detail,
                                               created_at)
                        VALUES ('tester', :action, 'ORDER', :targetId, :merchantId, '', :createdAt)
                        """)
                .param("action", action)
                .param("targetId", targetId)
                .param("merchantId", merchantId)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }

    private String insertBatch() {
        String id = "RB-" + UUID.randomUUID();
        jdbc.sql(
                        """
                        INSERT INTO recon_batch (id, biz_date, provider, status, total_count, matched_count,
                                                 diff_count, created_at, completed_at)
                        VALUES (:id, CURRENT_DATE - 1, 'fake', 'COMPLETED', 1, 0, 1, now(), now())
                        """)
                .param("id", id)
                .update();
        return id;
    }

    private void insertTicket(String batchId, String merchantId, String status, Instant createdAt) {
        long itemId = jdbc.sql(
                        """
                        INSERT INTO recon_item (batch_id, kind, biz_no, local_amount_minor, channel_amount_minor,
                                                local_status, channel_status, currency, diff_type, created_at,
                                                merchant_id)
                        VALUES (:batchId, 'PAYMENT', :bizNo, 1000, NULL, 'SUCCEEDED', NULL, 'CNY',
                                'LOCAL_ONLY', now(), :merchantId)
                        RETURNING id
                        """)
                .param("batchId", batchId)
                .param("bizNo", "BIZ-" + UUID.randomUUID())
                .param("merchantId", merchantId)
                .query(Long.class)
                .single();
        jdbc.sql(
                        """
                        INSERT INTO recon_diff_ticket (id, batch_id, recon_item_id, diff_type, status, remark,
                                                       created_at, updated_at)
                        VALUES (:id, :batchId, :itemId, 'LOCAL_ONLY', :status, NULL, :createdAt, now())
                        """)
                .param("id", "RT-" + UUID.randomUUID())
                .param("batchId", batchId)
                .param("itemId", itemId)
                .param("status", status)
                .param("createdAt", Timestamp.from(createdAt))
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

    private void seedUser(String username, String merchantId) {
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-" + username)
                .param("merchantId", merchantId)
                .param("username", username)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getJson(String cookie) {
        ResponseEntity<Map> response =
                rest.exchange("/api/console/overview", HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value(), "读取运营总览应成功");
        assertNotNull(response.getBody(), "运营总览响应体不能为空");
        return response.getBody();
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
