package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.rock.yichen.pay.core.money.Money;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
import java.util.UUID;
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
class RefundRecoveryIntegrationTest {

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
    private PaymentApplicationServiceImpl serviceImpl;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("阶段二未完成的 PROCESSING 退款单会被补偿任务收敛，且重复补偿不重复记账")
    void recoversStuckRefundWithoutDoublePosting() {
        long amountMinor = 10_000;
        String paymentId = service.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, unique("M"), Money.ofMinor(amountMinor, CNY), "测试订单", unique("IDEM")));
        String refundId = "RF-" + UUID.randomUUID().toString().replace("-", "");

        // 模拟进程在阶段一提交后、阶段二之前崩溃：支付单 REFUNDING、退款单 PROCESSING 且已超时
        Instant stale = Instant.now().minus(10, ChronoUnit.MINUTES);
        jdbc.sql(
                        """
                        UPDATE payment_order SET status = 'REFUNDING', updated_at = :stale
                        WHERE id = :id
                        """)
                .param("stale", java.sql.Timestamp.from(stale))
                .param("id", paymentId)
                .update();
        jdbc.sql(
                        """
                        INSERT INTO refund_order (
                            id, payment_order_id, idempotency_key, amount_minor, currency,
                            status, channel_refund_no, failure_reason, created_at, updated_at)
                        VALUES (
                            :id, :paymentOrderId, :idempotencyKey, :amountMinor, :currency,
                            'PROCESSING', NULL, NULL, :stale, :stale)
                        """)
                .param("id", refundId)
                .param("paymentOrderId", paymentId)
                .param("idempotencyKey", unique("RIDEM"))
                .param("amountMinor", amountMinor)
                .param("currency", "CNY")
                .param("stale", java.sql.Timestamp.from(stale))
                .update();

        assertEquals(1, serviceImpl.recoverStaleRefunds());

        assertEquals("REFUNDED", service.queryPayment(paymentId).status());
        assertEquals(amountMinor, service.queryPayment(paymentId).refundedMinor());
        assertEquals("SUCCEEDED", refundStatus(refundId));
        assertEquals(1, journalEntryCount("JE-REFUND-" + refundId));
        assertEquals(1, refundEventCount(refundId));

        // 已终态的单不会被再次处理，不会重复退款或重复记账
        assertEquals(0, serviceImpl.recoverStaleRefunds());
        assertEquals(amountMinor, service.queryPayment(paymentId).refundedMinor());
        assertEquals(1, journalEntryCount("JE-REFUND-" + refundId));
        assertEquals(1, refundEventCount(refundId));
    }

    private String refundStatus(String refundId) {
        return jdbc.sql("SELECT status FROM refund_order WHERE id = :id")
                .param("id", refundId)
                .query(String.class)
                .single();
    }

    private int journalEntryCount(String entryNo) {
        return jdbc.sql("SELECT COUNT(*) FROM journal_entry WHERE entry_no = :entryNo")
                .param("entryNo", entryNo)
                .query(Integer.class)
                .single();
    }

    private int refundEventCount(String refundId) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM outbox_event
                        WHERE aggregate_type = 'REFUND' AND aggregate_id = :id
                          AND event_type = 'refund.succeeded'
                        """)
                .param("id", refundId)
                .query(Integer.class)
                .single();
    }

    private String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}
