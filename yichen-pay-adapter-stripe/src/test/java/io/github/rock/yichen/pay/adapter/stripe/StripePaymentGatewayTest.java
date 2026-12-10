package io.github.rock.yichen.pay.adapter.stripe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.PaymentGateway;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Currency;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StripePaymentGatewayTest {

    private static final String WEBHOOK_SECRET = "whsec_test";
    private static final Currency CNY = Currency.getInstance("CNY");

    private static HttpServer server;
    private static String baseUrl;
    private static final AtomicReference<String> LAST_PATH = new AtomicReference<>();
    private static final AtomicReference<String> LAST_BODY = new AtomicReference<>();

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            LAST_PATH.set(exchange.getRequestURI().getPath());
            LAST_BODY.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));

            String body = exchange.getRequestURI().getPath().contains("/refunds")
                    ? "{\"id\":\"re_1\",\"status\":\"succeeded\"}"
                    : "{\"id\":\"pi_1\",\"status\":\"requires_payment_method\"}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    static void stopServer() {
        server.stop(0);
    }

    @Test
    @DisplayName("创建支付时按最小货币单位与元数据下单")
    void createsPaymentIntent() {
        PaymentGateway.ChannelOrder order = gateway()
                .create(new PaymentGateway.CreateRequest("PO-1", Money.ofMinor(1_000, CNY), "Pro 订阅", null, null));

        assertEquals("/v1/payment_intents", LAST_PATH.get());
        assertEquals("pi_1", order.channelTradeNo());
        assertEquals("requires_payment_method", order.status());
        assertTrue(LAST_BODY.get().contains("amount=1000"));
        assertTrue(LAST_BODY.get().contains("currency=cny"));
        assertTrue(LAST_BODY.get().contains("metadata%5BorderNo%5D=PO-1"));
    }

    @Test
    @DisplayName("退款状态统一转成大写，便于业务层判断")
    void normalizesRefundStatus() {
        PaymentGateway.ChannelRefund refund =
                gateway().refund(new PaymentGateway.RefundRequest("PO-1", "RF-1", Money.ofMinor(1_000, CNY), "用户取消"));

        assertEquals("/v1/refunds", LAST_PATH.get());
        assertEquals("re_1", refund.channelRefundNo());
        assertEquals("SUCCEEDED", refund.status());
        assertTrue(LAST_BODY.get().contains("payment_intent=PO-1"));
        assertTrue(LAST_BODY.get().contains("metadata%5BrefundNo%5D=RF-1"));
    }

    @Test
    @DisplayName("验签通过后能解析出订单号与支付结果")
    void parsesSignedNotification() {
        String payload =
                """
                {"type":"payment_intent.succeeded","data":{"object":{"id":"pi_1","metadata":{"orderNo":"PO-1"}}}}
                """;
        long timestamp = Instant.now().getEpochSecond();
        String signature = StripeSignatureVerifier.hmacHex(WEBHOOK_SECRET, timestamp + "." + payload);

        PaymentGateway.ChannelNotification notification = gateway()
                .verifyAndParseNotification(payload, Map.of("Stripe-Signature", "t=" + timestamp + ",v1=" + signature));

        assertEquals("PO-1", notification.orderNo());
        assertEquals("pi_1", notification.channelTradeNo());
        assertTrue(notification.succeeded());
    }

    private StripePaymentGateway gateway() {
        return new StripePaymentGateway("sk_test_123", WEBHOOK_SECRET, baseUrl);
    }
}
