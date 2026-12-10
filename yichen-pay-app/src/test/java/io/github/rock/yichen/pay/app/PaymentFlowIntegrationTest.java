package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.rock.yichen.pay.core.money.Money;
import java.util.Currency;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class PaymentFlowIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Currency CNY = Currency.getInstance("CNY");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private PaymentApplicationService service;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("创建支付单后处于 PAYING，并已拿到渠道交易号")
    void createsPaymentInPayingState() {
        String id = create(10_000, unique("IDEM"));

        PaymentApplicationService.PaymentDetail detail = service.queryPayment(id);

        assertEquals("PAYING", detail.status());
        assertEquals(10_000, detail.amountMinor());
        assertEquals("fake", detail.provider());
        assertNotNull(detail.channelTradeNo());
    }

    @Test
    @DisplayName("渠道回调把支付单推进到 SUCCEEDED，重复回调保持幂等")
    void completesPaymentThroughNotification() {
        String id = create(10_000, unique("IDEM"));

        service.handleNotification("fake", notifyBody(id), Map.of());
        assertEquals("SUCCEEDED", service.queryPayment(id).status());

        service.handleNotification("fake", notifyBody(id), Map.of());
        assertEquals("SUCCEEDED", service.queryPayment(id).status());
    }

    @Test
    @DisplayName("全额退款后支付单变为 REFUNDED")
    void refundsFullAmount() {
        String id = paidPayment(10_000);

        String refundId = service.refund(new PaymentApplicationService.RefundCommand(
                null, id, Money.ofMinor(10_000, CNY), unique("RIDEM"), "用户取消"));

        assertNotNull(refundId);
        PaymentApplicationService.PaymentDetail detail = service.queryPayment(id);
        assertEquals("REFUNDED", detail.status());
        assertEquals(10_000, detail.refundedMinor());
    }

    @Test
    @DisplayName("退款金额超过可退余额会被拒绝")
    void rejectsOverRefund() {
        String id = paidPayment(10_000);

        assertThrows(
                IllegalArgumentException.class,
                () -> service.refund(new PaymentApplicationService.RefundCommand(
                        null, id, Money.ofMinor(10_001, CNY), unique("RIDEM"), "超退")));
    }

    @Test
    @DisplayName("相同商户单号与幂等键重复创建，返回同一支付单")
    void createIsIdempotent() {
        String merchantOrderNo = unique("M");
        String idempotencyKey = unique("IDEM");

        String first = create(merchantOrderNo, 10_000, idempotencyKey);
        String second = create(merchantOrderNo, 10_000, idempotencyKey);

        assertEquals(first, second);
    }

    @Test
    @DisplayName("并发全额退款只有一个成功，不会超退")
    void concurrentRefundsDoNotOverRefund() throws Exception {
        String id = paidPayment(10_000);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<Boolean> refundTask = () -> {
            start.await();
            try {
                service.refund(new PaymentApplicationService.RefundCommand(
                        null, id, Money.ofMinor(10_000, CNY), unique("RIDEM"), "并发退款"));
                return true;
            } catch (RuntimeException ex) {
                return false;
            }
        };

        Future<Boolean> first = pool.submit(refundTask);
        Future<Boolean> second = pool.submit(refundTask);
        start.countDown();

        int successes = (first.get(10, TimeUnit.SECONDS) ? 1 : 0) + (second.get(10, TimeUnit.SECONDS) ? 1 : 0);
        pool.shutdown();

        assertEquals(1, successes);
        assertEquals(10_000, service.queryPayment(id).refundedMinor());
    }

    @Test
    @DisplayName("支付与退款各生成一张平衡凭证，重复回调不重复记账")
    void postsBalancedLedgerEntries() {
        String id = paidPayment(10_000);
        service.handleNotification("fake", notifyBody(id), Map.of());

        Integer paymentLines = jdbc.sql("SELECT COUNT(*) FROM journal_line WHERE entry_no = :entryNo")
                .param("entryNo", "JE-PAY-" + id)
                .query(Integer.class)
                .single();
        assertEquals(2, paymentLines);

        String refundId = service.refund(new PaymentApplicationService.RefundCommand(
                null, id, Money.ofMinor(4_000, CNY), unique("RIDEM"), "部分退款"));

        Integer refundLines = jdbc.sql("SELECT COUNT(*) FROM journal_line WHERE entry_no = :entryNo")
                .param("entryNo", "JE-REFUND-" + refundId)
                .query(Integer.class)
                .single();
        assertEquals(2, refundLines);

        Integer unbalanced = jdbc.sql(
                        """
                        SELECT COUNT(*) FROM (
                            SELECT entry_no,
                                   SUM(CASE WHEN direction = 'DEBIT' THEN amount_minor ELSE -amount_minor END) AS diff
                            FROM journal_line
                            GROUP BY entry_no
                        ) t WHERE diff <> 0
                        """)
                .query(Integer.class)
                .single();
        assertEquals(0, unbalanced);

        Long netReceivable = jdbc.sql(
                        """
                        SELECT COALESCE(SUM(CASE WHEN direction = 'DEBIT' THEN amount_minor ELSE -amount_minor END), 0)
                        FROM journal_line
                        WHERE account_code = '1101' AND entry_no IN (:pay, :refund)
                        """)
                .param("pay", "JE-PAY-" + id)
                .param("refund", "JE-REFUND-" + refundId)
                .query(Long.class)
                .single();
        assertEquals(6_000L, netReceivable);
    }

    private String paidPayment(long amountMinor) {
        String id = create(amountMinor, unique("IDEM"));
        service.handleNotification("fake", notifyBody(id), Map.of());
        return id;
    }

    private String create(long amountMinor, String idempotencyKey) {
        return create(unique("M"), amountMinor, idempotencyKey);
    }

    private String create(String merchantOrderNo, long amountMinor, String idempotencyKey) {
        return service.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, merchantOrderNo, Money.ofMinor(amountMinor, CNY), "测试订单", idempotencyKey));
    }

    private String notifyBody(String orderNo) {
        return "orderNo=" + orderNo + "&status=SUCCEEDED";
    }

    private String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}
