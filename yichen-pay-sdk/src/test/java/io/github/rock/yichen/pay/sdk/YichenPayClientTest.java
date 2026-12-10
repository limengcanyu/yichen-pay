package io.github.rock.yichen.pay.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.rock.yichen.pay.sdk.model.CreatePaymentRequest;
import io.github.rock.yichen.pay.sdk.model.PaymentDetail;
import io.github.rock.yichen.pay.sdk.model.RefundRequest;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class YichenPayClientTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("创建支付发送请求并解析支付单号")
    void createPaymentSendsRequestAndParsesId() throws IOException {
        AtomicReference<String> received = new AtomicReference<>();
        AtomicReference<String> method = new AtomicReference<>();
        start("/api/payments", exchange -> {
            method.set(exchange.getRequestMethod());
            received.set(readBody(exchange));
            respond(exchange, 201, "{\"id\":\"PO-1\"}");
        });

        String id = client(2).createPayment(new CreatePaymentRequest("M-1", 9900, "CNY", "Pro 订阅", "idem-1"));

        assertEquals("PO-1", id);
        assertEquals("POST", method.get());
        assertTrue(received.get().contains("\"merchantOrderNo\":\"M-1\""));
        assertTrue(received.get().contains("\"amountMinor\":9900"));
        assertTrue(received.get().contains("\"idempotencyKey\":\"idem-1\""));
    }

    @Test
    @DisplayName("查询支付单解析时间与金额字段")
    void getPaymentParsesDetail() throws IOException {
        start("/api/payments/PO-1", exchange -> {
            assertEquals("GET", exchange.getRequestMethod());
            respond(
                    exchange,
                    200,
                    """
                    {"id":"PO-1","merchantOrderNo":"M-1","amountMinor":9900,"currency":"CNY",
                     "status":"SUCCEEDED","provider":"fake","channelTradeNo":"fake-1","refundedMinor":0,
                     "createdAt":"2026-12-04T00:00:00Z","updatedAt":"2026-12-04T00:01:00Z"}
                    """);
        });

        PaymentDetail detail = client(2).getPayment("PO-1");

        assertEquals("PO-1", detail.id());
        assertEquals(9900, detail.amountMinor());
        assertEquals("SUCCEEDED", detail.status());
        assertEquals(Instant.parse("2026-12-04T00:01:00Z"), detail.updatedAt());
    }

    @Test
    @DisplayName("退款请求发送金额与幂等键并解析退款单号")
    void refundSendsRequestAndParsesId() throws IOException {
        AtomicReference<String> received = new AtomicReference<>();
        start("/api/payments/PO-1/refunds", exchange -> {
            received.set(readBody(exchange));
            respond(exchange, 201, "{\"id\":\"RF-1\"}");
        });

        String id = client(2).refund("PO-1", new RefundRequest(3000, "CNY", "refund-1", "部分退款"));

        assertEquals("RF-1", id);
        assertTrue(received.get().contains("\"amountMinor\":3000"));
        assertTrue(received.get().contains("\"idempotencyKey\":\"refund-1\""));
    }

    @Test
    @DisplayName("4xx 直接抛出异常且不重试")
    void clientErrorIsNotRetried() throws IOException {
        AtomicInteger attempts = new AtomicInteger();
        start("/api/payments", exchange -> {
            attempts.incrementAndGet();
            respond(exchange, 400, "{\"message\":\"退款金额超过可退余额: 0\"}");
        });

        YichenPayException ex = assertThrows(YichenPayException.class, () -> client(2)
                .createPayment(new CreatePaymentRequest("M-1", 9900, "CNY", "订阅", "idem-1")));

        assertEquals(400, ex.statusCode());
        assertEquals("退款金额超过可退余额: 0", ex.getMessage());
        assertEquals(1, attempts.get());
    }

    @Test
    @DisplayName("5xx 按配置重试后成功")
    void serverErrorIsRetried() throws IOException {
        AtomicInteger attempts = new AtomicInteger();
        start("/api/payments", exchange -> {
            if (attempts.getAndIncrement() == 0) {
                respond(exchange, 503, "");
                return;
            }
            respond(exchange, 201, "{\"id\":\"PO-2\"}");
        });

        String id = client(1).createPayment(new CreatePaymentRequest("M-2", 100, "CNY", "订阅", "idem-2"));

        assertEquals("PO-2", id);
        assertEquals(2, attempts.get());
    }

    @Test
    @DisplayName("配置 API Key 后所有请求携带 X-API-Key")
    void configuredApiKeyIsSent() throws IOException {
        AtomicReference<String> apiKey = new AtomicReference<>();
        start("/api/payments/PO-1", exchange -> {
            apiKey.set(exchange.getRequestHeaders().getFirst("X-API-Key"));
            respond(
                    exchange,
                    200,
                    """
                    {"id":"PO-1","merchantOrderNo":"M-1","amountMinor":100,"currency":"CNY",
                     "status":"PAYING","provider":"fake","channelTradeNo":"fake-1","refundedMinor":0,
                     "createdAt":"2026-12-04T00:00:00Z","updatedAt":"2026-12-04T00:00:00Z"}
                    """);
        });

        YichenPayClient client = YichenPayClient.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .apiKey("test-secret")
                .build();
        client.getPayment("PO-1");

        assertEquals("test-secret", apiKey.get());
    }

    private YichenPayClient client(int maxRetries) {
        return YichenPayClient.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .maxRetries(maxRetries)
                .retryBackoff(Duration.ofMillis(1))
                .build();
    }

    private void start(String path, Handler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(path, exchange -> {
            try {
                handler.handle(exchange);
            } finally {
                exchange.close();
            }
        });
        server.start();
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @FunctionalInterface
    private interface Handler {
        void handle(HttpExchange exchange) throws IOException;
    }
}
