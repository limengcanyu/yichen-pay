package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.PaymentGateway;
import java.util.Currency;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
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

/**
 * 支付创建与渠道回调的并发行为：创建预占只打一次渠道、回调可从 CREATED 推进、
 * 并发重复通知不产生 409 也不重复记账。
 */
@SpringBootTest(properties = {"yichen.gateway=stub", "yichen.gateways=stub,fake"})
@Testcontainers
@Execution(ExecutionMode.SAME_THREAD)
@Import(PaymentApplicationServiceConcurrencyTest.StubGatewayConfig.class)
class PaymentApplicationServiceConcurrencyTest {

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

    private ExecutorService pool;

    @BeforeEach
    void setUp() {
        StubGateway.reset();
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void tearDown() {
        StubGateway.releaseAll();
        pool.shutdownNow();
    }

    @Test
    @DisplayName("同一幂等键并发创建只调用一次渠道，两个调用返回同一支付单")
    void concurrentCreateCallsChannelOnce() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        StubGateway.blockNextCreate(entered, release);
        String merchantOrderNo = unique("M");
        PaymentApplicationService.CreatePaymentCommand command = command(merchantOrderNo, unique("IDEM"));

        Future<String> first = pool.submit(() -> service.createPayment(command));
        assertTrue(entered.await(10, TimeUnit.SECONDS), "首个请求应已进入渠道下单");

        String secondId = service.createPayment(command);
        release.countDown();
        String firstId = first.get(10, TimeUnit.SECONDS);

        assertEquals(firstId, secondId);
        assertEquals(1, StubGateway.createAttempts.get());
        assertEquals(1, countPaymentOrders(merchantOrderNo));
        assertEquals("PAYING", service.queryPayment(firstId).status());
    }

    @Test
    @DisplayName("渠道回调可从 CREATED 直接推进到 SUCCEEDED 并记账")
    void notificationAdvancesCreatedOrder() {
        String orderNo = unique("PO");
        insertCreatedOrder(orderNo);

        service.handleNotification("stub", "orderNo=" + orderNo + "&status=SUCCEEDED", Map.of());

        PaymentApplicationService.PaymentDetail detail = service.queryPayment(orderNo);
        assertEquals("SUCCEEDED", detail.status());
        assertEquals("stub", detail.provider());
        assertEquals(1, countJournalEntries(orderNo));
    }

    @Test
    @DisplayName("并发的重复回调都被接受，且只记一次账、只发一条事件")
    void concurrentNotificationsApplyOnce() throws Exception {
        String orderNo = service.createPayment(command(unique("M"), unique("IDEM")));
        CountDownLatch start = new CountDownLatch(1);

        Future<?> first = pool.submit(() -> notifyAfter(start, orderNo));
        Future<?> second = pool.submit(() -> notifyAfter(start, orderNo));
        start.countDown();
        first.get(10, TimeUnit.SECONDS);
        second.get(10, TimeUnit.SECONDS);

        assertEquals("SUCCEEDED", service.queryPayment(orderNo).status());
        assertEquals(1, countJournalEntries(orderNo));
        assertEquals(1, countOutboxEvents(orderNo, "payment.succeeded"));
    }

    private void notifyAfter(CountDownLatch start, String orderNo) {
        try {
            assertTrue(start.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
        service.handleNotification("stub", "orderNo=" + orderNo + "&status=SUCCEEDED", Map.of());
    }

    private void insertCreatedOrder(String orderNo) {
        jdbc.sql(
                        """
                        INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,
                                                   amount_minor, currency, status, created_at, updated_at, version)
                        VALUES (:id, 'MRC-DEFAULT', :merchantOrderNo, :idempotencyKey,
                                1000, 'CNY', 'CREATED', now(), now(), 1)
                        """)
                .param("id", orderNo)
                .param("merchantOrderNo", unique("M"))
                .param("idempotencyKey", unique("IDEM"))
                .update();
    }

    private int countPaymentOrders(String merchantOrderNo) {
        return jdbc.sql("SELECT COUNT(*) FROM payment_order WHERE merchant_order_no = :merchantOrderNo")
                .param("merchantOrderNo", merchantOrderNo)
                .query(Integer.class)
                .single();
    }

    private int countJournalEntries(String orderNo) {
        return jdbc.sql("SELECT COUNT(*) FROM journal_entry WHERE entry_no = :entryNo")
                .param("entryNo", "JE-PAY-" + orderNo)
                .query(Integer.class)
                .single();
    }

    private int countOutboxEvents(String orderNo, String eventType) {
        return jdbc.sql(
                        "SELECT COUNT(*) FROM outbox_event WHERE aggregate_id = :aggregateId AND event_type = :eventType")
                .param("aggregateId", orderNo)
                .param("eventType", eventType)
                .query(Integer.class)
                .single();
    }

    private PaymentApplicationService.CreatePaymentCommand command(String merchantOrderNo, String idempotencyKey) {
        return new PaymentApplicationService.CreatePaymentCommand(
                null, merchantOrderNo, Money.ofMinor(1_000, CNY), "并发测试", idempotencyKey);
    }

    private String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    @TestConfiguration
    static class StubGatewayConfig {

        @Bean
        PaymentGateway stubGateway() {
            return new StubGateway();
        }
    }

    /** 可控渠道：首次下单可阻塞，通知解析只认 {@code orderNo=...&status=...}。 */
    static final class StubGateway implements PaymentGateway {

        static final AtomicInteger createAttempts = new AtomicInteger();
        private static volatile CountDownLatch entered;
        private static volatile CountDownLatch release;

        static void reset() {
            createAttempts.set(0);
            entered = null;
            release = null;
        }

        static void blockNextCreate(CountDownLatch enteredLatch, CountDownLatch releaseLatch) {
            entered = enteredLatch;
            release = releaseLatch;
        }

        static void releaseAll() {
            CountDownLatch current = release;
            if (current != null) {
                current.countDown();
            }
        }

        @Override
        public String provider() {
            return "stub";
        }

        @Override
        public ChannelOrder create(CreateRequest request) {
            createAttempts.incrementAndGet();
            CountDownLatch enteredLatch = entered;
            CountDownLatch releaseLatch = release;
            entered = null;
            release = null;
            if (enteredLatch != null) {
                enteredLatch.countDown();
            }
            if (releaseLatch != null) {
                try {
                    if (!releaseLatch.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("渠道阻塞等待超时");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }
            return new ChannelOrder(request.orderNo(), "stub-" + request.orderNo(), "PENDING", "{}");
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
            Map<String, String> params = new java.util.HashMap<>();
            for (String pair : rawBody.split("&")) {
                String[] kv = pair.split("=", 2);
                if (kv.length == 2) {
                    params.put(kv[0], kv[1]);
                }
            }
            String orderNo = params.getOrDefault("orderNo", "");
            boolean succeeded = "SUCCEEDED".equals(params.get("status"));
            return new ChannelNotification(orderNo, "stub-" + orderNo, succeeded, rawBody);
        }
    }
}
