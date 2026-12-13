package io.github.rock.yichen.pay.sdk;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.github.rock.yichen.pay.sdk.model.CreatePaymentRequest;
import io.github.rock.yichen.pay.sdk.model.IdResponse;
import io.github.rock.yichen.pay.sdk.model.PaymentDetail;
import io.github.rock.yichen.pay.sdk.model.RefundRequest;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;

/**
 * 易宸支付 API 的轻量 Java 客户端，仅依赖 JDK {@link HttpClient} 与 Jackson。
 * <p>
 * 所有写接口都要求调用方提供幂等键；网络异常与 5xx 会按 {@code maxRetries} 自动重试，
 * 4xx 直接抛出 {@link YichenPayException}。
 */
public final class YichenPayClient {

    private static final String JSON_CONTENT_TYPE = "application/json";
    private static final String API_KEY_HEADER = "X-API-Key";

    private final URI baseUri;
    private final HttpClient http;
    private final ObjectMapper mapper;
    private final Duration requestTimeout;
    private final int maxRetries;
    private final Duration retryBackoff;
    private final String apiKey;

    private YichenPayClient(Builder builder) {
        this.baseUri = URI.create(stripTrailingSlash(builder.baseUrl));
        this.http = builder.http != null
                ? builder.http
                : HttpClient.newBuilder().connectTimeout(builder.requestTimeout).build();
        this.mapper = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
        this.requestTimeout = builder.requestTimeout;
        this.maxRetries = Math.max(builder.maxRetries, 0);
        this.retryBackoff = builder.retryBackoff;
        this.apiKey = builder.apiKey;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** 创建支付单，返回支付单号；相同幂等键返回已存在的单号。 */
    public String createPayment(CreatePaymentRequest request) {
        Objects.requireNonNull(request, "request");
        requireText(request.idempotencyKey(), "idempotencyKey");
        IdResponse response = execute("POST", "/api/payments", request, new TypeReference<IdResponse>() {});
        return response.id();
    }

    /** 查询支付单详情。 */
    public PaymentDetail getPayment(String paymentId) {
        requireText(paymentId, "paymentId");
        return execute("GET", "/api/payments/" + paymentId, null, new TypeReference<PaymentDetail>() {});
    }

    /** 发起退款，返回退款单号；相同幂等键返回已存在的退款单号。 */
    public String refund(String paymentId, RefundRequest request) {
        requireText(paymentId, "paymentId");
        Objects.requireNonNull(request, "request");
        requireText(request.idempotencyKey(), "idempotencyKey");
        IdResponse response =
                execute("POST", "/api/payments/" + paymentId + "/refunds", request, new TypeReference<IdResponse>() {});
        return response.id();
    }

    private <T> T execute(String method, String path, Object body, TypeReference<T> type) {
        for (int attempt = 0; ; attempt++) {
            try {
                HttpRequest.Builder request = HttpRequest.newBuilder(baseUri.resolve(path))
                        .timeout(requestTimeout)
                        .header("Accept", JSON_CONTENT_TYPE);
                if (apiKey != null && !apiKey.isBlank()) {
                    request.header(API_KEY_HEADER, apiKey);
                }
                if (body == null) {
                    request.method(method, HttpRequest.BodyPublishers.noBody());
                } else {
                    request.header("Content-Type", JSON_CONTENT_TYPE)
                            .method(method, HttpRequest.BodyPublishers.ofString(toJson(body), StandardCharsets.UTF_8));
                }

                HttpResponse<String> response =
                        http.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                int status = response.statusCode();
                if (status >= 200 && status < 300) {
                    return fromJson(response.body(), type);
                }
                if (status >= 500 && attempt < maxRetries) {
                    sleepBeforeRetry(attempt);
                    continue;
                }
                throw new YichenPayException(status, errorMessage(response.body(), status));
            } catch (IOException ex) {
                if (attempt < maxRetries) {
                    sleepBeforeRetry(attempt);
                    continue;
                }
                throw new YichenPayException(0, "请求失败: " + ex.getMessage(), ex);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new YichenPayException(0, "请求被中断", ex);
            }
        }
    }

    private void sleepBeforeRetry(int attempt) {
        try {
            Thread.sleep(retryBackoff.toMillis() * (attempt + 1));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new YichenPayException(0, "重试被中断", ex);
        }
    }

    private String toJson(Object body) {
        try {
            return mapper.writeValueAsString(body);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("请求序列化失败", ex);
        }
    }

    private <T> T fromJson(String body, TypeReference<T> type) {
        try {
            return mapper.readValue(body, type);
        } catch (JsonProcessingException ex) {
            throw new YichenPayException(0, "响应解析失败: " + ex.getOriginalMessage(), ex);
        }
    }

    private String errorMessage(String body, int status) {
        try {
            var node = mapper.readTree(body);
            if (node != null && node.hasNonNull("message")) {
                return node.get("message").asText();
            }
        } catch (JsonProcessingException ignored) {
            // 非 JSON 响应，退回原始报文
        }
        return body == null || body.isBlank() ? "HTTP " + status : body.substring(0, Math.min(body.length(), 500));
    }

    private static String stripTrailingSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空");
        }
    }

    public static final class Builder {

        /** 服务端地址，构建客户端时去除末尾斜杠。 */
        private String baseUrl;
        /** 可选的自定义 HTTP 客户端；为空时使用默认配置。 */
        private HttpClient http;
        /** 单次请求超时，默认 10 秒。 */
        private Duration requestTimeout = Duration.ofSeconds(10);
        /** 可重试失败的最大重试次数，默认 2 次。 */
        private int maxRetries = 2;
        /** 重试退避基数，默认 200 毫秒。 */
        private Duration retryBackoff = Duration.ofMillis(200);
        /** 服务端配置的 API Key；为空时不发送鉴权头。 */
        private String apiKey;

        private Builder() {}

        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        public Builder httpClient(HttpClient http) {
            this.http = http;
            return this;
        }

        /** 服务端配置 YICHEN_API_KEY 时设置同一密钥；留空则不发送鉴权头。 */
        public Builder apiKey(String apiKey) {
            this.apiKey = apiKey;
            return this;
        }

        public Builder requestTimeout(Duration requestTimeout) {
            this.requestTimeout = requestTimeout;
            return this;
        }

        public Builder maxRetries(int maxRetries) {
            this.maxRetries = maxRetries;
            return this;
        }

        public Builder retryBackoff(Duration retryBackoff) {
            this.retryBackoff = retryBackoff;
            return this;
        }

        public YichenPayClient build() {
            requireText(baseUrl, "baseUrl");
            Objects.requireNonNull(requestTimeout, "requestTimeout");
            Objects.requireNonNull(retryBackoff, "retryBackoff");
            return new YichenPayClient(this);
        }
    }
}
