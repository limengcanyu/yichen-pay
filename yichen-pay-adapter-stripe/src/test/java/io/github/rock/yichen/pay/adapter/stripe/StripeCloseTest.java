package io.github.rock.yichen.pay.adapter.stripe;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.github.rock.yichen.pay.core.port.ChannelException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 用桩 HTTP 验证 Stripe 关单的状态码语义（ADR 0083）：幂等取消、不可取消、临时故障，
 * 不依赖真实 Stripe 凭据。
 */
class StripeCloseTest {

    private static final String CANCELED_ERROR =
            """
            {"error": {"code": "payment_intent_unexpected_state",
                       "message": "You cannot cancel this PaymentIntent because it has a status of canceled.",
                       "payment_intent": {"id": "pi_1", "status": "canceled"}}}
            """;

    private static final String SUCCEEDED_ERROR =
            """
            {"error": {"code": "payment_intent_unexpected_state",
                       "message": "You cannot cancel this PaymentIntent because it has a status of succeeded.",
                       "payment_intent": {"id": "pi_1", "status": "succeeded"}}}
            """;

    private static HttpServer server;
    private static String baseUrl;
    private static int nextStatus = 200;
    private static String nextBody = "{\"id\": \"pi_1\", \"status\": \"canceled\"}";
    private static final List<String> PATHS = new ArrayList<>();

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            PATHS.add(exchange.getRequestURI().getPath());
            byte[] bytes = nextBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(nextStatus, bytes.length);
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

    @BeforeEach
    void reset() {
        nextStatus = 200;
        nextBody = "{\"id\": \"pi_1\", \"status\": \"canceled\"}";
        PATHS.clear();
    }

    @Test
    @DisplayName("2xx 视为关单成功，且请求打到 cancel 端点")
    void successOnTwoHundred() {
        StripePaymentGateway gateway = new StripePaymentGateway("sk_test_123", "whsec_test", baseUrl);

        gateway.close("pi_1");

        assertTrue(PATHS.get(0).endsWith("/v1/payment_intents/pi_1/cancel"));
    }

    @Test
    @DisplayName("4xx 但意图已是 canceled：按幂等成功返回，不抛异常")
    void alreadyCanceledIsIdempotentSuccess() {
        StripePaymentGateway gateway = new StripePaymentGateway("sk_test_123", "whsec_test", baseUrl);
        nextStatus = 400;
        nextBody = CANCELED_ERROR;

        gateway.close("pi_1");
    }

    @Test
    @DisplayName("4xx 且意图已成功：抛不可重试异常，由业务层转 409")
    void succeededIntentIsNotRetryable() {
        StripePaymentGateway gateway = new StripePaymentGateway("sk_test_123", "whsec_test", baseUrl);
        nextStatus = 400;
        nextBody = SUCCEEDED_ERROR;

        ChannelException ex = assertThrows(ChannelException.class, () -> gateway.close("pi_1"));
        assertFalse(ex.retryable(), "意图已成功属于业务失败，重试无意义");
    }

    @Test
    @DisplayName("5xx 抛可重试异常，本地应保持原状等待重试")
    void serverErrorIsRetryable() {
        StripePaymentGateway gateway = new StripePaymentGateway("sk_test_123", "whsec_test", baseUrl);
        nextStatus = 503;
        nextBody = "{\"error\": {\"type\": \"api_error\"}}";

        ChannelException ex = assertThrows(ChannelException.class, () -> gateway.close("pi_1"));
        assertTrue(ex.retryable());
    }
}
