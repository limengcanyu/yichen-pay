package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.gateway.FakePaymentGateway;
import io.github.rock.yichen.pay.app.payment.PaymentCloseRejectedException;
import io.github.rock.yichen.pay.core.money.Money;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Currency;
import java.util.Map;
import java.util.NoSuchElementException;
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

/**
 * 关单（ADR 0083）：先渠道后本地、幂等、关单后的迟到回调只留观测。
 */
@SpringBootTest
@Testcontainers
class PaymentCloseIntegrationTest {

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
    private FakePaymentGateway fakeGateway;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private MeterRegistry registry;

    @Test
    @DisplayName("PAYING 单关单：渠道侧关闭，本地落 CLOSED，且发出关闭指标")
    void closesPayingOrderAtChannelAndLocally() {
        String id = createPaidPending();
        String tradeNo = service.queryPayment(id).channelTradeNo();
        double before = closeCount();

        PaymentApplicationService.PaymentDetail closed = service.closePayment(null, id);

        assertEquals("CLOSED", closed.status());
        assertTrue(fakeGateway.isClosed(tradeNo), "渠道侧应已关闭");
        assertEquals(before + 1, closeCount());
        assertEquals("CLOSED", service.queryPayment(id).status());
    }

    @Test
    @DisplayName("重复关单幂等：不报错、不再调用渠道、状态保持 CLOSED")
    void closeIsIdempotent() {
        String id = createPaidPending();
        service.closePayment(null, id);
        double afterFirst = closeCount();

        PaymentApplicationService.PaymentDetail second = service.closePayment(null, id);

        assertEquals("CLOSED", second.status());
        assertEquals(afterFirst, closeCount(), "已关闭的单不应再次计数");
    }

    @Test
    @DisplayName("关单后迟到的成功通知：保持 CLOSED、不记账，只累加迟到回调指标")
    void lateCallbackAfterCloseKeepsClosed() {
        String id = createPaidPending();
        String tradeNo = service.queryPayment(id).channelTradeNo();
        service.closePayment(null, id);
        double before = lateCallbacks();

        service.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());

        assertEquals("CLOSED", service.queryPayment(id).status());
        assertTrue(fakeGateway.isClosed(tradeNo));
        assertEquals(before + 1, lateCallbacks());
        Integer entries = jdbc.sql("SELECT COUNT(*) FROM journal_entry WHERE entry_no = :entryNo")
                .param("entryNo", "JE-PAY-" + id)
                .query(Integer.class)
                .single();
        assertEquals(0, entries, "已关闭的单不应补记支付凭证");
    }

    @Test
    @DisplayName("已支付单不能关单，抛拒绝异常且状态不变")
    void rejectsCloseForSucceededOrder() {
        String id = createPaidPending();
        service.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());

        assertThrows(PaymentCloseRejectedException.class, () -> service.closePayment(null, id));
        assertEquals("SUCCEEDED", service.queryPayment(id).status());
    }

    @Test
    @DisplayName("渠道拒绝关闭时本地不动，仍为 PAYING，可以稍后重试")
    void channelRefusalLeavesOrderPending() {
        String id = createPaidPending();
        jdbc.sql("UPDATE payment_order SET channel_trade_no = :tradeNo WHERE id = :id")
                .param("tradeNo", "uncancelable-" + id)
                .param("id", id)
                .update();

        assertThrows(PaymentCloseRejectedException.class, () -> service.closePayment(null, id));
        assertEquals("PAYING", service.queryPayment(id).status());
    }

    @Test
    @DisplayName("尚未提交渠道的单（CREATED、无交易号）不调渠道，直接关闭")
    void closesCreatedOrderWithoutChannelCall() {
        String id = createPaidPending();
        jdbc.sql("UPDATE payment_order SET status = 'CREATED', channel_trade_no = NULL WHERE id = :id")
                .param("id", id)
                .update();

        PaymentApplicationService.PaymentDetail closed = service.closePayment(null, id);

        assertEquals("CLOSED", closed.status());
    }

    @Test
    @DisplayName("商户范围外的单按不存在处理，不能关单")
    void closeRespectsMerchantScope() {
        String id = createPaidPending();

        assertThrows(NoSuchElementException.class, () -> service.closePayment("MRC-OTHER", id));
        assertEquals("PAYING", service.queryPayment(id).status());
    }

    private String createPaidPending() {
        String id = service.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, unique("M"), Money.ofMinor(10_000, CNY), "测试订单", unique("IDEM")));
        assertNotNull(service.queryPayment(id).channelTradeNo());
        return id;
    }

    private double closeCount() {
        return registry.get("yichen.payments").tag("result", "closed").counter().count();
    }

    private double lateCallbacks() {
        var counter = registry.find("yichen.payments.late_callbacks").counter();
        assertNotNull(counter, "迟到回调计数器应已注册");
        assertFalse(Double.isNaN(counter.count()));
        return counter.count();
    }

    private String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}
