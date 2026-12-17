package io.github.rock.yichen.pay.adapter.stripe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.github.rock.yichen.pay.core.port.ChannelException;
import io.github.rock.yichen.pay.core.port.PaymentGateway.ChannelCharge;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 用桩 HTTP 验证 Stripe 的只读回查（PaymentIntent Search）：状态映射、查不到与渠道故障的处理。
 * 不依赖真实 Stripe 凭据。
 */
class StripeQueryChargeTest {

    private static final String SEARCH_PATH = "/v1/payment_intents/search";

    private static final String SUCCEEDED =
            """
            {"object": "search_result",
             "data": [{"id": "pi_ok", "status": "succeeded"}]}
            """;

    private static final String CANCELED =
            """
            {"object": "search_result",
             "data": [{"id": "pi_canceled", "status": "canceled"}]}
            """;

    private static final String DECLINED =
            """
            {"object": "search_result",
             "data": [{"id": "pi_declined", "status": "requires_payment_method",
                       "last_payment_error": {"decline_code": "insufficient_funds", "code": "card_declined"}}]}
            """;

    private static final String NOT_ATTEMPTED =
            """
            {"object": "search_result",
             "data": [{"id": "pi_fresh", "status": "requires_payment_method"}]}
            """;

    private static final String PROCESSING =
            """
            {"object": "search_result",
             "data": [{"id": "pi_processing", "status": "processing"}]}
            """;

    private static final String EMPTY = """
            {"object": "search_result", "data": []}
            """;

    private static HttpServer server;
    private static String baseUrl;
    private static volatile String nextBody = EMPTY;
    private static volatile int nextStatus = 200;
    private static final List<String> QUERIES = new ArrayList<>();

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            QUERIES.add(exchange.getRequestURI().getPath() + "?" + query);
            byte[] bytes = nextBody.getBytes(java.nio.charset.StandardCharsets.UTF_8);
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

    @Test
    @DisplayName("渠道记录为 succeeded 时回查返回成功，并带出 PaymentIntent 号")
    void returnsSucceeded() {
        nextStatus = 200;
        nextBody = SUCCEEDED;

        Optional<ChannelCharge> result = gateway().queryCharge("PO-1");

        assertTrue(result.isPresent());
        assertTrue(result.get().succeeded());
        assertEquals("pi_ok", result.get().channelTradeNo());
        assertEquals("PO-1", result.get().orderNo());
        assertTrue(QUERIES.get(QUERIES.size() - 1).startsWith(SEARCH_PATH), "应按 metadata.orderNo 调用 Search");
        assertTrue(QUERIES.get(QUERIES.size() - 1).contains("metadata"), "查询表达式应带 metadata.orderNo");
    }

    @Test
    @DisplayName("渠道记录为 canceled 时回查返回失败")
    void returnsFailedForCanceled() {
        nextStatus = 200;
        nextBody = CANCELED;

        ChannelCharge result = gateway().queryCharge("PO-2").orElseThrow();

        assertFalse(result.succeeded());
        assertEquals("canceled", result.failureCode());
    }

    @Test
    @DisplayName("确有扣款尝试但被拒时回查带出拒付码")
    void returnsDeclineCode() {
        nextStatus = 200;
        nextBody = DECLINED;

        ChannelCharge result = gateway().queryCharge("PO-3").orElseThrow();

        assertFalse(result.succeeded());
        assertEquals("insufficient_funds", result.failureCode());
    }

    @Test
    @DisplayName("从未尝试扣款与仍在处理中的单都保持结果未知")
    void keepsUnknownStates() {
        nextStatus = 200;
        nextBody = NOT_ATTEMPTED;
        assertTrue(gateway().queryCharge("PO-4").isEmpty(), "没有 last_payment_error 说明没扣过，不能判失败");

        nextBody = PROCESSING;
        assertTrue(gateway().queryCharge("PO-5").isEmpty(), "processing 仍未终结");
    }

    @Test
    @DisplayName("渠道侧没有该单的记录时返回空，不判失败")
    void returnsEmptyWhenNotFound() {
        nextStatus = 200;
        nextBody = EMPTY;

        assertTrue(gateway().queryCharge("PO-6").isEmpty());
    }

    @Test
    @DisplayName("渠道 5xx 抛可重试异常，4xx 抛不可重试异常")
    void mapsChannelErrors() {
        nextStatus = 500;
        nextBody = "{\"error\":{\"message\":\"boom\"}}";
        ChannelException retryable =
                assertThrows(ChannelException.class, () -> gateway().queryCharge("PO-7"));
        assertTrue(retryable.retryable());

        nextStatus = 400;
        nextBody = "{\"error\":{\"message\":\"bad query\"}}";
        ChannelException fatal =
                assertThrows(ChannelException.class, () -> gateway().queryCharge("PO-8"));
        assertFalse(fatal.retryable());
    }

    private static StripePaymentGateway gateway() {
        return new StripePaymentGateway("sk_test_123", "whsec_test", baseUrl);
    }
}
