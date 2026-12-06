package io.github.rock.yichen.pay.app;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.ChannelException;
import io.github.rock.yichen.pay.core.port.PaymentGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Currency;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(properties = "yichen.gateway=unstable")
@Testcontainers
@Execution(ExecutionMode.SAME_THREAD)
@Import(GatewayFallbackIntegrationTest.StubGatewayConfig.class)
class GatewayFallbackIntegrationTest {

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

    @BeforeEach
    void resetStub() {
        UnstableGateway.attempts.set(0);
        UnstableGateway.retryable = true;
    }

    @Test
    @DisplayName("首选渠道可重试失败时降级到下一个渠道并记录实际渠道")
    void fallsBackToNextChannel() {
        String id = service.createPayment(command(unique("M"), unique("IDEM")));

        PaymentApplicationService.PaymentDetail detail = service.queryPayment(id);
        assertEquals("PAYING", detail.status());
        assertEquals("fake", detail.provider());
        assertEquals(1, UnstableGateway.attempts.get());
    }

    @Test
    @DisplayName("不可重试的渠道错误立即失败，不降级也不落单")
    void failsFastOnNonRetryableError() {
        UnstableGateway.retryable = false;
        String merchantOrderNo = unique("M");

        assertThrows(ChannelException.class, () -> service.createPayment(command(merchantOrderNo, unique("IDEM"))));

        assertEquals(1, UnstableGateway.attempts.get());
        Integer persisted = jdbc.sql("SELECT COUNT(*) FROM payment_order WHERE merchant_order_no = :merchantOrderNo")
                .param("merchantOrderNo", merchantOrderNo)
                .query(Integer.class)
                .single();
        assertEquals(0, persisted);
    }

    private PaymentApplicationService.CreatePaymentCommand command(String merchantOrderNo, String idempotencyKey) {
        return new PaymentApplicationService.CreatePaymentCommand(
                null, merchantOrderNo, Money.ofMinor(1_000, CNY), "测试订单", idempotencyKey);
    }

    private String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    @TestConfiguration
    static class StubGatewayConfig {

        @Bean
        PaymentGateway unstableGateway() {
            return new UnstableGateway();
        }
    }

    static final class UnstableGateway implements PaymentGateway {

        static final AtomicInteger attempts = new AtomicInteger();
        static volatile boolean retryable = true;

        @Override
        public String provider() {
            return "unstable";
        }

        @Override
        public ChannelOrder create(CreateRequest request) {
            attempts.incrementAndGet();
            throw new ChannelException("模拟渠道不可用", retryable);
        }

        @Override
        public ChannelOrder query(String channelTradeNo) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ChannelRefund refund(RefundRequest request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void close(String channelTradeNo) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ChannelNotification verifyAndParseNotification(String rawBody, Map<String, String> headers) {
            throw new UnsupportedOperationException();
        }
    }
}
