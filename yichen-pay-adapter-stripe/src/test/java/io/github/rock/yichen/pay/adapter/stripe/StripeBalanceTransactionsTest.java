package io.github.rock.yichen.pay.adapter.stripe;

import com.sun.net.httpserver.HttpServer;
import io.github.rock.yichen.pay.core.port.ChannelStatementPort.ChannelStatementRecord;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用桩 HTTP 验证 Stripe 余额流水的拉取、分页与映射，不依赖真实 Stripe 凭据。
 */
class StripeBalanceTransactionsTest {

    private static final String PAGE_1 = """
            {
              "object": "list",
              "has_more": true,
              "data": [
                {"id": "bt_1", "type": "charge", "amount": 9900, "currency": "cny",
                 "created": 1733356800, "source": {"id": "ch_1", "payment_intent": "pi_1"}},
                {"id": "bt_2", "type": "refund", "amount": -3000, "currency": "cny",
                 "created": 1733356801, "source": {"id": "re_1", "payment_intent": "pi_1"}},
                {"id": "bt_3", "type": "adjustment", "amount": 100, "currency": "cny",
                 "created": 1733356802, "source": {"id": "adj_1"}},
                {"id": "bt_4", "type": "charge", "amount": 0, "currency": "cny",
                 "created": 1733356803, "source": {"id": "ch_2", "payment_intent": "pi_zero"}},
                {"id": "bt_5", "type": "charge", "amount": 500, "currency": "cny",
                 "created": 1733356804, "source": {"id": "ch_3"}}
              ]
            }
            """;

    private static final String PAGE_2 = """
            {
              "object": "list",
              "has_more": false,
              "data": [
                {"id": "bt_6", "type": "charge", "amount": 2000, "currency": "usd",
                 "created": 1733356900, "source": {"id": "ch_4", "payment_intent": "pi_2"}}
              ]
            }
            """;

    private static HttpServer server;
    private static String baseUrl;
    private static final List<String> QUERIES = new ArrayList<>();

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            URI uri = exchange.getRequestURI();
            String query = uri.getQuery();
            if (query != null) {
                QUERIES.add(query);
            }
            String body = query != null && query.contains("starting_after") ? PAGE_2 : PAGE_1;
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
    @DisplayName("分页拉取余额流水，映射支付与退款并过滤无关类型")
    void fetchesAndMapsBalanceTransactions() {
        StripePaymentGateway gateway =
                new StripePaymentGateway("sk_test_123", "whsec_test", baseUrl);

        Instant from = Instant.ofEpochSecond(1733356800);
        Instant to = Instant.ofEpochSecond(1733357000);
        List<ChannelStatementRecord> records = gateway.fetch(from, to);

        assertEquals(3, records.size(), "charge/refund 映射 3 条，过滤 adjustment、零金额与缺单号");
        assertRecord(records.get(0), "PAYMENT", "pi_1", 9900, "CNY");
        assertRecord(records.get(1), "REFUND", "re_1", 3000, "CNY");
        assertRecord(records.get(2), "PAYMENT", "pi_2", 2000, "USD");

        assertEquals(2, QUERIES.size(), "翻页应请求两次");
        assertTrue(QUERIES.get(0).contains("created[gte]=1733356800"));
        assertTrue(QUERIES.get(0).contains("created[lt]=1733357000"));
        assertTrue(QUERIES.get(0).contains("expand[]=data.source"));
        assertTrue(QUERIES.get(1).contains("starting_after=bt_5"),
                "第二页应以第一页最后一条 id 作为 starting_after");
    }

    private static void assertRecord(ChannelStatementRecord record, String kind, String bizNo,
                                     long amount, String currency) {
        assertEquals(kind, record.kind().name());
        assertEquals(bizNo, record.bizNo());
        assertEquals(amount, record.amountMinor());
        assertEquals(currency, record.currency());
        assertEquals("SUCCEEDED", record.status());
    }
}
