package io.github.rock.yichen.pay.app.webhook;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.core.money.Money;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Currency;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.webhook.max-attempts=2",
            "yichen.webhook.base-backoff-seconds=0",
            "yichen.webhook.poll-interval-ms=3600000",
            "yichen.webhook.initial-delay-ms=3600000"
        })
@Testcontainers
@Execution(ExecutionMode.SAME_THREAD)
class WebhookIntegrationTest {

    private static final String SECRET = "whsec_integration";
    private static final String MERCHANT_SECRET = "whsec_merchant";
    private static final String DEFAULT_MERCHANT = "MRC-DEFAULT";
    private static final Currency CNY = Currency.getInstance("CNY");
    private static final AtomicInteger RESPONSE_CODE = new AtomicInteger(200);
    private static final AtomicReference<String> LAST_BODY = new AtomicReference<>();
    private static final Map<String, String> LAST_HEADERS = new ConcurrentHashMap<>();
    private static final AtomicReference<String> MERCHANT_BODY = new AtomicReference<>();
    private static final Map<String, String> MERCHANT_HEADERS = new ConcurrentHashMap<>();

    private static final HttpServer SERVER = startServer();

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add(
                "yichen.webhook.endpoint",
                () -> "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/hook");
        registry.add("yichen.webhook.secret", () -> SECRET);
    }

    @Autowired
    private PaymentApplicationService service;

    @Autowired
    private WebhookDispatcher dispatcher;

    @Autowired
    private WebhookSigner signer;

    @Autowired
    private WebhookProperties properties;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void reset() {
        RESPONSE_CODE.set(200);
        LAST_BODY.set(null);
        LAST_HEADERS.clear();
        MERCHANT_BODY.set(null);
        MERCHANT_HEADERS.clear();
        jdbc.sql("DELETE FROM outbox_event").update();
        jdbc.sql("DELETE FROM merchant_webhook_config").update();
    }

    @AfterAll
    static void stopServer() {
        SERVER.stop(0);
    }

    @Test
    @DisplayName("支付成功后写入 Outbox，并按 HMAC 签名投递")
    void deliversSignedPaymentEvent() {
        String paymentId = paidPayment();

        assertEquals("PENDING", outboxStatus(paymentId));
        assertEquals(1, dispatcher.dispatchOnce());
        assertEquals("SENT", outboxStatus(paymentId));
        assertEquals(1, outboxAttempts(paymentId));

        String body = LAST_BODY.get();
        assertNotNull(body);
        assertTrue(body.contains("\"eventType\":\"payment.succeeded\""));
        assertTrue(body.contains("\"merchantId\":\"" + DEFAULT_MERCHANT + "\""));
        assertTrue(body.contains(paymentId));

        String timestamp = header("X-Yichen-Timestamp");
        assertNotNull(timestamp);
        assertEquals("v1=" + signer.sign(SECRET, timestamp, body), header("X-Yichen-Signature"));
        assertEquals("payment.succeeded", header("X-Yichen-Event-Type"));
        String eventId = header("X-Yichen-Event-Id");
        assertNotNull(eventId);
        assertTrue(eventId.startsWith("EV-"));
    }

    @Test
    @DisplayName("投递失败保持 PENDING，退避后重试成功标记 SENT")
    void retriesAfterFailure() {
        RESPONSE_CODE.set(500);
        String paymentId = paidPayment();

        assertEquals(0, dispatcher.dispatchOnce());
        assertEquals("PENDING", outboxStatus(paymentId));
        assertEquals(1, outboxAttempts(paymentId));

        RESPONSE_CODE.set(200);
        assertEquals(1, dispatcher.dispatchOnce());
        assertEquals("SENT", outboxStatus(paymentId));
        assertEquals(2, outboxAttempts(paymentId));
    }

    @Test
    @DisplayName("超过最大投递次数标记 DEAD 并保留错误")
    void marksDeadAfterMaxAttempts() {
        RESPONSE_CODE.set(500);
        String paymentId = paidPayment();

        assertEquals(0, dispatcher.dispatchOnce());
        assertEquals(0, dispatcher.dispatchOnce());

        assertEquals("DEAD", outboxStatus(paymentId));
        assertEquals(2, outboxAttempts(paymentId));
        String error = jdbc.sql(
                        """
                        SELECT last_error FROM outbox_event
                        WHERE aggregate_type = 'PAYMENT' AND aggregate_id = :id
                          AND event_type = 'payment.succeeded'
                        """)
                .param("id", paymentId)
                .query(String.class)
                .single();
        assertTrue(error.contains("500"));
    }

    @Test
    @DisplayName("重复回调不会重复写入事件")
    void duplicateNotificationDoesNotDuplicateEvent() {
        String paymentId = paidPayment();
        service.handleNotification("fake", notifyBody(paymentId), Map.of());

        Integer count = jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE aggregate_id = :id")
                .param("id", paymentId)
                .query(Integer.class)
                .single();
        assertEquals(1, count);
    }

    @Test
    @DisplayName("进程崩溃遗留的 SENDING 事件会被回收并重新投递")
    void reclaimsStaleSendingEvent() {
        String paymentId = paidPayment();
        jdbc.sql(
                        """
                        UPDATE outbox_event
                        SET status = 'SENDING', attempts = 1, claimed_at = :claimedAt
                        WHERE aggregate_type = 'PAYMENT' AND aggregate_id = :id
                          AND event_type = 'payment.succeeded'
                        """)
                .param(
                        "claimedAt",
                        java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(600)))
                .param("id", paymentId)
                .update();

        assertEquals(1, dispatcher.dispatchOnce());
        assertEquals("SENT", outboxStatus(paymentId));
        assertEquals(2, outboxAttempts(paymentId));
    }

    @Test
    @DisplayName("按事件商户投递到商户端点并使用商户密钥签名")
    void deliversToMerchantEndpoint() {
        seedMerchantConfig(true);

        String paymentId = paidPayment();

        assertEquals(DEFAULT_MERCHANT, outboxMerchant(paymentId));
        assertEquals(1, dispatcher.dispatchOnce());

        // 全局端点不应收到该事件
        assertNull(LAST_BODY.get());
        String body = MERCHANT_BODY.get();
        assertNotNull(body);
        assertTrue(body.contains("\"merchantId\":\"" + DEFAULT_MERCHANT + "\""));
        String timestamp = merchantHeader("X-Yichen-Timestamp");
        assertNotNull(timestamp);
        assertEquals("v1=" + signer.sign(MERCHANT_SECRET, timestamp, body), merchantHeader("X-Yichen-Signature"));
    }

    @Test
    @DisplayName("商户配置停用时回退全局端点与密钥")
    void fallsBackToGlobalWhenMerchantDisabled() {
        seedMerchantConfig(false);

        paidPayment();

        assertEquals(1, dispatcher.dispatchOnce());

        assertNull(MERCHANT_BODY.get());
        String body = LAST_BODY.get();
        assertNotNull(body);
        String timestamp = header("X-Yichen-Timestamp");
        assertNotNull(timestamp);
        assertEquals("v1=" + signer.sign(SECRET, timestamp, body), header("X-Yichen-Signature"));
    }

    @Test
    @DisplayName("无全局端点时跳过未配置商户的事件，不阻塞已配置商户")
    void skipsUnconfiguredMerchantWithoutGlobalFallback() {
        String originalEndpoint = properties.getEndpoint();
        String originalSecret = properties.getSecret();
        try {
            properties.setEndpoint("");
            properties.setSecret("");
            jdbc.sql(
                            """
                            INSERT INTO outbox_event (
                                id, aggregate_type, aggregate_id, event_type, merchant_id,
                                payload_json, status, attempts, next_attempt_at, created_at)
                            VALUES ('EV-UNCONFIGURED', 'PAYMENT', 'PO-UNCONFIGURED',
                                    'payment.succeeded', NULL, '{}', 'PENDING', 0,
                                    now() - interval '1 minute', now() - interval '1 minute')
                            """)
                    .update();
            seedMerchantConfig(true);
            paidPayment();

            assertEquals(1, dispatcher.dispatchOnce());

            assertNotNull(MERCHANT_BODY.get());
            assertNull(LAST_BODY.get());
            assertEquals(
                    "PENDING",
                    jdbc.sql("SELECT status FROM outbox_event WHERE id = 'EV-UNCONFIGURED'")
                            .query(String.class)
                            .single());
            assertEquals(
                    0,
                    jdbc.sql("SELECT attempts FROM outbox_event WHERE id = 'EV-UNCONFIGURED'")
                            .query(Integer.class)
                            .single());
        } finally {
            properties.setEndpoint(originalEndpoint);
            properties.setSecret(originalSecret);
        }
    }

    private void seedMerchantConfig(boolean enabled) {
        jdbc.sql(
                        """
                        INSERT INTO merchant_webhook_config (
                            merchant_id, endpoint, secret, enabled, created_at, updated_at)
                        VALUES (:merchantId, :endpoint, :secret, :enabled, now(), now())
                        ON CONFLICT (merchant_id) DO UPDATE
                        SET endpoint = EXCLUDED.endpoint,
                            secret = EXCLUDED.secret,
                            enabled = EXCLUDED.enabled
                        """)
                .param("merchantId", DEFAULT_MERCHANT)
                .param("endpoint", merchantEndpoint())
                .param("secret", MERCHANT_SECRET)
                .param("enabled", enabled)
                .update();
    }

    private String merchantEndpoint() {
        return "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/merchant-hook";
    }

    private String outboxMerchant(String paymentOrderId) {
        return jdbc.sql(
                        """
                        SELECT merchant_id FROM outbox_event
                        WHERE aggregate_type = 'PAYMENT' AND aggregate_id = :id
                          AND event_type = 'payment.succeeded'
                        """)
                .param("id", paymentOrderId)
                .query(String.class)
                .single();
    }

    private String merchantHeader(String name) {
        return MERCHANT_HEADERS.entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
    }

    private String paidPayment() {
        String id = service.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, unique("M"), Money.ofMinor(1_000, CNY), "测试订单", unique("IDEM")));
        service.handleNotification("fake", notifyBody(id), Map.of());
        return id;
    }

    private String outboxStatus(String paymentOrderId) {
        return jdbc.sql(
                        """
                        SELECT status FROM outbox_event
                        WHERE aggregate_type = 'PAYMENT' AND aggregate_id = :id
                          AND event_type = 'payment.succeeded'
                        """)
                .param("id", paymentOrderId)
                .query(String.class)
                .single();
    }

    private int outboxAttempts(String paymentOrderId) {
        return jdbc.sql(
                        """
                        SELECT attempts FROM outbox_event
                        WHERE aggregate_type = 'PAYMENT' AND aggregate_id = :id
                          AND event_type = 'payment.succeeded'
                        """)
                .param("id", paymentOrderId)
                .query(Integer.class)
                .single();
    }

    private String header(String name) {
        return LAST_HEADERS.entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
    }

    private String notifyBody(String orderNo) {
        return "orderNo=" + orderNo + "&status=SUCCEEDED";
    }

    private String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    private static HttpServer startServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/hook", exchange -> {
                LAST_BODY.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                exchange.getRequestHeaders().forEach((name, values) -> {
                    if (!values.isEmpty()) {
                        LAST_HEADERS.put(name, values.get(0));
                    }
                });
                byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(RESPONSE_CODE.get(), body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.createContext("/merchant-hook", exchange -> {
                MERCHANT_BODY.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                exchange.getRequestHeaders().forEach((name, values) -> {
                    if (!values.isEmpty()) {
                        MERCHANT_HEADERS.put(name, values.get(0));
                    }
                });
                byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(RESPONSE_CODE.get(), body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
