package io.github.rock.yichen.pay.adapter.stripe;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.rock.yichen.pay.core.port.ChannelException;
import io.github.rock.yichen.pay.core.port.ChannelStatementPort;
import io.github.rock.yichen.pay.core.port.PaymentGateway;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Stripe 渠道适配器。直接调用 Stripe REST API，不依赖官方 SDK。
 */
public class StripePaymentGateway implements PaymentGateway, ChannelStatementPort {

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(20);

    private final String secretKey;
    private final String baseUrl;
    private final HttpClient http;
    private final ObjectMapper json = new ObjectMapper();
    private final StripeSignatureVerifier signatureVerifier;

    public StripePaymentGateway(String secretKey, String webhookSecret, String baseUrl) {
        this(secretKey, webhookSecret, baseUrl, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build());
    }

    StripePaymentGateway(String secretKey, String webhookSecret, String baseUrl, HttpClient http) {
        this.secretKey = Objects.requireNonNull(secretKey, "secretKey");
        this.baseUrl = Objects.requireNonNull(baseUrl, "baseUrl");
        this.http = Objects.requireNonNull(http, "http");
        this.signatureVerifier = new StripeSignatureVerifier(webhookSecret, Duration.ofSeconds(300));
    }

    @Override
    public String provider() {
        return "stripe";
    }

    @Override
    public ChannelOrder create(CreateRequest request) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("amount", String.valueOf(request.amount().minorUnits()));
        form.put("currency", request.amount().currency().getCurrencyCode().toLowerCase());
        form.put("automatic_payment_methods[enabled]", "true");
        form.put("metadata[orderNo]", request.orderNo());
        if (request.subject() != null) {
            form.put("description", request.subject());
        }

        JsonNode response = postForm("/v1/payment_intents", form);
        return new ChannelOrder(
                request.orderNo(),
                response.path("id").asText(),
                response.path("status").asText(),
                response.toString());
    }

    @Override
    public ChannelOrder query(String channelTradeNo) {
        JsonNode response = get("/v1/payment_intents/" + channelTradeNo);
        return new ChannelOrder(
                response.path("metadata").path("orderNo").asText(null),
                response.path("id").asText(),
                response.path("status").asText(),
                response.toString());
    }

    @Override
    public ChannelRefund refund(RefundRequest request) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("payment_intent", request.paymentOrderNo());
        form.put("amount", String.valueOf(request.amount().minorUnits()));
        form.put("metadata[refundNo]", request.refundNo());
        if (request.reason() != null) {
            form.put("metadata[reason]", request.reason());
        }

        // 以退款单号作为幂等键，崩溃补偿重复调用时渠道返回同一退款结果
        JsonNode response = postForm("/v1/refunds", form, Map.of("Idempotency-Key", request.refundNo()));
        return new ChannelRefund(
                request.refundNo(),
                response.path("id").asText(),
                response.path("status").asText().toUpperCase(),
                response.toString());
    }

    @Override
    public void close(String channelTradeNo) {
        postForm("/v1/payment_intents/" + channelTradeNo + "/cancel", Map.of());
    }

    @Override
    public ChannelNotification verifyAndParseNotification(String rawBody, Map<String, String> headers) {
        String signature = headers.entrySet().stream()
                .filter(entry -> "Stripe-Signature".equalsIgnoreCase(entry.getKey()))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);

        signatureVerifier.verify(rawBody, signature, Instant.now());

        JsonNode event = readTree(rawBody);
        String type = event.path("type").asText();
        JsonNode object = event.path("data").path("object");
        String orderNo = object.path("metadata").path("orderNo").asText(null);
        if (orderNo == null || orderNo.isBlank()) {
            throw new IllegalArgumentException("Stripe 通知缺少 metadata.orderNo");
        }

        return new ChannelNotification(
                orderNo,
                object.path("id").asText(null),
                "payment_intent.succeeded".equals(type),
                rawBody);
    }

    /**
     * Stripe 对账流水留桩。正式实现应调用 Balance Transactions / Payouts API 拉取结算流水。
     */
    @Override
    public List<ChannelStatementRecord> fetch(Instant fromInclusive, Instant toExclusive) {
        throw new UnsupportedOperationException("Stripe 对账流水尚未接入");
    }

    private JsonNode postForm(String path, Map<String, String> form) {
        return postForm(path, form, Map.of());
    }

    private JsonNode postForm(String path, Map<String, String> form, Map<String, String> headers) {
        HttpRequest.Builder builder = requestBuilder(path)
                .header("Content-Type", "application/x-www-form-urlencoded");
        headers.forEach(builder::header);
        HttpRequest request = builder
                .POST(HttpRequest.BodyPublishers.ofString(encode(form)))
                .build();
        return send(request);
    }

    private JsonNode get(String path) {
        return send(requestBuilder(path).GET().build());
    }

    private HttpRequest.Builder requestBuilder(String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Authorization", "Bearer " + secretKey)
                .timeout(REQUEST_TIMEOUT);
    }

    private JsonNode send(HttpRequest request) {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 300) {
                // 5xx 与 429 视为临时故障，可换渠道重试；4xx 多为参数或鉴权错误，不降级
                boolean retryable = response.statusCode() >= 500 || response.statusCode() == 429;
                throw new ChannelException(
                        "Stripe 调用失败: " + response.statusCode() + " " + response.body(), retryable);
            }
            return readTree(response.body());
        } catch (IOException ex) {
            throw new ChannelException("Stripe 调用异常", true, ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ChannelException("Stripe 调用被中断", true, ex);
        }
    }

    private JsonNode readTree(String body) {
        try {
            return json.readTree(body);
        } catch (IOException ex) {
            throw new IllegalArgumentException("Stripe 响应不是合法 JSON", ex);
        }
    }

    private String encode(Map<String, String> form) {
        return form.entrySet().stream()
                .map(entry -> URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8)
                        + "=" + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }
}
