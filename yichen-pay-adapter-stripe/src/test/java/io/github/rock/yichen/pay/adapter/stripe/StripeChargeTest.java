package io.github.rock.yichen.pay.adapter.stripe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.ChannelException;
import io.github.rock.yichen.pay.core.port.PaymentGateway.ChannelCharge;
import io.github.rock.yichen.pay.core.port.PaymentGateway.ChargeRequest;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Currency;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 用桩 HTTP 验证 Stripe 免密扣款的表单、结果映射与错误分类，不依赖真实凭据。
 */
class StripeChargeTest {

    private static HttpServer server;
    private static String baseUrl;
    private static volatile int status = 200;
    private static volatile String responseBody = "{}";
    private static volatile String lastForm;
    private static volatile String lastIdempotencyKey;

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            lastForm = URLDecoder.decode(
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8),
                    StandardCharsets.UTF_8);
            lastIdempotencyKey = exchange.getRequestHeaders().getFirst("Idempotency-Key");
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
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
        status = 200;
        responseBody = "{}";
        lastForm = null;
        lastIdempotencyKey = null;
    }

    @Test
    @DisplayName("扣款成功时用免密参数确认 PaymentIntent，并透传幂等键")
    void chargesWithOffSessionForm() {
        responseBody = "{\"id\":\"pi_1\",\"status\":\"succeeded\"}";

        ChannelCharge result = gateway().charge(request("tok_visa"));

        assertTrue(result.succeeded());
        assertEquals("pi_1", result.channelTradeNo());
        assertTrue(lastForm.contains("off_session=true"));
        assertTrue(lastForm.contains("confirm=true"));
        assertTrue(lastForm.contains("payment_method=tok_visa"));
        assertTrue(lastForm.contains("amount=19900"));
        assertTrue(lastForm.contains("currency=cny"));
        assertTrue(lastForm.contains("metadata[orderNo]=PO-1"));
        assertEquals("PAY-INV-1-A1", lastIdempotencyKey);
    }

    @Test
    @DisplayName("卡被拒返回 402 视为业务失败，带 decline_code 且不抛异常")
    void mapsDeclineToBusinessFailure() {
        status = 402;
        responseBody = "{\"error\":{\"code\":\"card_declined\",\"decline_code\":\"insufficient_funds\"}}";

        ChannelCharge result = gateway().charge(request("tok_visa"));

        assertFalse(result.succeeded());
        assertEquals("insufficient_funds", result.failureCode());
    }

    @Test
    @DisplayName("渠道 5xx 抛出可重试异常，由调用方按结果未知处理")
    void throwsRetryableOnServerError() {
        status = 500;
        responseBody = "{\"error\":{\"message\":\"boom\"}}";

        ChannelException error =
                assertThrows(ChannelException.class, () -> gateway().charge(request("tok_visa")));

        assertTrue(error.retryable());
    }

    private StripePaymentGateway gateway() {
        return new StripePaymentGateway("sk_test_123", "whsec_test", baseUrl);
    }

    private ChargeRequest request(String token) {
        return new ChargeRequest("PO-1", Money.ofMinor(19900, Currency.getInstance("CNY")), token, "PAY-INV-1-A1");
    }
}
