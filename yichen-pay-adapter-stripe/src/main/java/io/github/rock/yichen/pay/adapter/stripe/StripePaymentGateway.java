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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
        this(
                secretKey,
                webhookSecret,
                baseUrl,
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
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

    /**
     * 关闭 PaymentIntent（ADR 0083）。语义与其它调用不同，因此不用通用的 {@code postForm}：
     * <ul>
     *   <li>2xx 视为关单成功；</li>
     *   <li>4xx 且错误体里 {@code payment_intent.status = canceled} 视为已关闭，按幂等成功返回；</li>
     *   <li>其它 4xx（典型是 {@code payment_intent_unexpected_state}，意图已被确认成功）抛不可重试异常，
     *       由业务层转成 409，不落本地关闭；</li>
     *   <li>5xx / 429 / IO 抛可重试异常，本地不动，调用方重试即可。</li>
     * </ul>
     */
    @Override
    public void close(String channelTradeNo) {
        HttpRequest request = requestBuilder("/v1/payment_intents/" + channelTradeNo + "/cancel")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(encode(Map.of())))
                .build();
        HttpResponse<String> response = sendRaw(request);
        int status = response.statusCode();
        if (status < 300) {
            return;
        }
        String body = response.body();
        if (status >= 400 && status < 500 && "canceled".equals(paymentIntentStatus(body))) {
            // 已经关闭过：渠道是一个状态机，重复取消等于同一结果
            return;
        }
        boolean retryable = status >= 500 || status == 429;
        throw new ChannelException("Stripe 关单失败: " + status + " " + body, retryable);
    }

    /** 从错误体里取 {@code error.payment_intent.status}；结构不符时返回空串。 */
    private String paymentIntentStatus(String body) {
        try {
            return readTree(body)
                    .path("error")
                    .path("payment_intent")
                    .path("status")
                    .asText("");
        } catch (RuntimeException ex) {
            return "";
        }
    }

    @Override
    public boolean supportsCharge() {
        return true;
    }

    /**
     * 免密扣款：用已保存的 {@code payment_method} 直接确认 PaymentIntent（{@code off_session=true}）。
     * <p>
     * 卡被拒返回 402，属于业务失败，落 {@code succeeded=false} 并带 {@code decline_code}，
     * 不抛异常、不触发换渠道；5xx 与 429 仍按临时故障抛出，由调用方按结果未知处理。
     * 幂等键由调用方给出（账单号 + 尝试序号），重试同一尝试不会重复扣款。
     */
    @Override
    public ChannelCharge charge(ChargeRequest request) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("amount", String.valueOf(request.amount().minorUnits()));
        form.put("currency", request.amount().currency().getCurrencyCode().toLowerCase());
        form.put("payment_method", request.token());
        form.put("confirm", "true");
        form.put("off_session", "true");
        form.put("metadata[orderNo]", request.orderNo());

        HttpRequest httpRequest = requestBuilder("/v1/payment_intents")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Idempotency-Key", request.idempotencyKey())
                .POST(HttpRequest.BodyPublishers.ofString(encode(form)))
                .build();
        HttpResponse<String> response = sendRaw(httpRequest);
        JsonNode body = readTree(response.body());

        if (response.statusCode() == 402) {
            JsonNode error = body.path("error");
            String code = error.path("decline_code").asText(error.path("code").asText("card_declined"));
            return new ChannelCharge(request.orderNo(), null, false, code, response.body());
        }
        if (response.statusCode() >= 300) {
            boolean retryable = response.statusCode() >= 500 || response.statusCode() == 429;
            throw new ChannelException("Stripe 扣款失败: " + response.statusCode() + " " + response.body(), retryable);
        }

        String status = body.path("status").asText();
        boolean succeeded = "succeeded".equals(status);
        return new ChannelCharge(
                request.orderNo(), body.path("id").asText(null), succeeded, succeeded ? null : status, response.body());
    }

    /**
     * 按 {@code metadata.orderNo} 只读回查 PaymentIntent（ADR 0036），用于结果未知的扣款收口。
     * <p>
     * Search 索引有分钟级延迟，调用方只在「安静 10 分钟以上」的单上使用。查不到记录、状态仍在处理中
     * 都返回空，表示「仍然未知」；只有拿到终态才给出结论，不猜。
     */
    @Override
    public Optional<ChannelCharge> queryCharge(String orderNo) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("query", "metadata['orderNo']:'" + orderNo + "'");
        query.put("limit", "1");
        JsonNode page = get("/v1/payment_intents/search", query);
        JsonNode data = page.path("data");
        if (!data.isArray() || data.isEmpty()) {
            return Optional.empty();
        }
        JsonNode intent = data.get(0);
        String status = intent.path("status").asText();
        String tradeNo = intent.path("id").asText(null);
        String raw = intent.toString();
        return switch (status) {
            case "succeeded" -> Optional.of(new ChannelCharge(orderNo, tradeNo, true, null, raw));
            case "canceled" -> Optional.of(new ChannelCharge(orderNo, tradeNo, false, "canceled", raw));
            case "requires_payment_method" -> {
                String declineCode = declineCode(intent);
                // 没有 last_payment_error 说明这笔根本没尝试过扣款，仍按未知处理，交人工核对
                yield declineCode == null
                        ? Optional.empty()
                        : Optional.of(new ChannelCharge(orderNo, tradeNo, false, declineCode, raw));
            }
            default -> Optional.empty();
        };
    }

    /** 取拒付原因：优先 {@code decline_code}，其次 {@code code}；没有失败信息时返回 null。 */
    private String declineCode(JsonNode intent) {
        JsonNode error = intent.path("last_payment_error");
        if (error.isMissingNode() || error.isNull()) {
            return null;
        }
        String declineCode = error.path("decline_code").asText(null);
        if (declineCode == null || declineCode.isBlank()) {
            declineCode = error.path("code").asText(null);
        }
        return declineCode == null || declineCode.isBlank() ? "requires_payment_method" : declineCode;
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
                orderNo, object.path("id").asText(null), "payment_intent.succeeded".equals(type), rawBody);
    }

    /**
     * 拉取 Stripe 余额流水（Balance Transactions），仅保留支付与退款两类，映射为对账记录。
     * <p>
     * 支付流水的 source 为 Charge，其 payment_intent 对本地 channel_trade_no；
     * 退款流水的 source 为 Refund，其 id 对本地 channel_refund_no。
     */
    @Override
    public List<ChannelStatementRecord> fetch(Instant fromInclusive, Instant toExclusive) {
        List<ChannelStatementRecord> records = new ArrayList<>();
        String startingAfter = null;
        do {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("created[gte]", String.valueOf(fromInclusive.getEpochSecond()));
            params.put("created[lt]", String.valueOf(toExclusive.getEpochSecond()));
            params.put("limit", "100");
            params.put("expand[]", "data.source");
            if (startingAfter != null) {
                params.put("starting_after", startingAfter);
            }
            JsonNode page = get("/v1/balance_transactions", params);
            JsonNode data = page.path("data");
            for (JsonNode item : data) {
                ChannelStatementRecord record = mapBalanceTransaction(item);
                if (record != null) {
                    records.add(record);
                }
            }
            boolean hasMore = page.path("has_more").asBoolean(false);
            startingAfter = hasMore && data.size() > 0
                    ? data.get(data.size() - 1).path("id").asText(null)
                    : null;
        } while (startingAfter != null);
        return records;
    }

    private ChannelStatementRecord mapBalanceTransaction(JsonNode item) {
        String type = item.path("type").asText();
        JsonNode source = item.path("source");
        String bizNo;
        ChannelStatementPort.Kind kind;
        switch (type) {
            case "charge" -> {
                bizNo = source.path("payment_intent").asText(null);
                kind = ChannelStatementPort.Kind.PAYMENT;
            }
            case "refund" -> {
                bizNo = source.path("id").asText(null);
                kind = ChannelStatementPort.Kind.REFUND;
            }
            default -> {
                return null;
            }
        }
        if (bizNo == null || bizNo.isBlank()) {
            return null;
        }
        long amount = Math.abs(item.path("amount").asLong());
        if (amount <= 0) {
            return null;
        }
        String currency = item.path("currency").asText(null);
        if (currency == null || currency.isBlank()) {
            return null;
        }
        long created = item.path("created").asLong();
        return new ChannelStatementRecord(
                kind, bizNo, amount, currency.toUpperCase(), "SUCCEEDED", Instant.ofEpochSecond(created));
    }

    private JsonNode postForm(String path, Map<String, String> form) {
        return postForm(path, form, Map.of());
    }

    private JsonNode postForm(String path, Map<String, String> form, Map<String, String> headers) {
        HttpRequest.Builder builder = requestBuilder(path).header("Content-Type", "application/x-www-form-urlencoded");
        headers.forEach(builder::header);
        HttpRequest request =
                builder.POST(HttpRequest.BodyPublishers.ofString(encode(form))).build();
        return send(request);
    }

    private JsonNode get(String path) {
        return send(requestBuilder(path).GET().build());
    }

    private JsonNode get(String path, Map<String, String> query) {
        return send(requestBuilder(path + "?" + encode(query)).GET().build());
    }

    private HttpRequest.Builder requestBuilder(String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Authorization", "Bearer " + secretKey)
                .timeout(REQUEST_TIMEOUT);
    }

    private JsonNode send(HttpRequest request) {
        HttpResponse<String> response = sendRaw(request);
        if (response.statusCode() >= 300) {
            // 5xx 与 429 视为临时故障，可换渠道重试；4xx 多为参数或鉴权错误，不降级
            boolean retryable = response.statusCode() >= 500 || response.statusCode() == 429;
            throw new ChannelException("Stripe 调用失败: " + response.statusCode() + " " + response.body(), retryable);
        }
        return readTree(response.body());
    }

    /** 发请求但不解释状态码，供需要区分业务失败（402）的调用方使用。 */
    private HttpResponse<String> sendRaw(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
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
                .map(entry -> URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }
}
