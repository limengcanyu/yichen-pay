# Java SDK

`yichen-pay-sdk` 是基于 JDK `HttpClient` 的轻量客户端，只额外依赖 Jackson，
与 [API 契约](api.md)保持一致。

## 安装

```bash
mvn -pl yichen-pay-sdk install   # 从源码安装
```

标签发布后，GitHub Release 也提供 `yichen-pay-sdk-<版本>.jar` 与 `SHA256SUMS`。
当前尚未发布 Maven Central；直接使用 JAR 时需同时提供 Jackson 依赖。

```xml
<dependency>
  <groupId>io.github.rock</groupId>
  <artifactId>yichen-pay-sdk</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
```

## 使用

```java
YichenPayClient client = YichenPayClient.builder()
        .baseUrl("http://localhost:8080")
        .apiKey("your-secret") // 服务端配置 YICHEN_API_KEY 时设置
        .build();

String paymentId = client.createPayment(
        new CreatePaymentRequest("M-1001", 9900, "CNY", "Pro 订阅", "idem-1001"));

PaymentDetail detail = client.getPayment(paymentId);

String refundId = client.refund(paymentId,
        new RefundRequest(9900, "CNY", "refund-1", "取消"));
```

## 重试与错误

- 网络异常与 `5xx` 按 `maxRetries`（默认 2）重试，退避为 `200ms × 次数`
- `4xx` 不重试，直接抛 `YichenPayException`，包含 `statusCode()` 与服务端 `message`
- 鉴权失败为 `401`，请求体过大为 `413`，触发限流为 `429`；均由调用方降速或修正请求后重试
- 所有写接口都由调用方提供幂等键，服务端以数据库唯一索引兜底

```java
try {
    client.refund(paymentId, request);
} catch (YichenPayException ex) {
    if (ex.statusCode() == 400) {
        // 参数错误或超额退款
    }
}
```

## 校验出站 Webhook

接收易宸投递的事件时，按 `X-Yichen-Timestamp`、`X-Yichen-Signature` 与原始报文验签：

```java
WebhookSignatureVerifier.verify(
        secret, timestamp, rawBody, signatureHeader,
        Instant.now(), Duration.ofMinutes(5));
```

签名规则为 `v1 = hex(HMAC-SHA256(secret, timestamp + "." + body))`，
超出时间窗口或签名不一致会抛 `IllegalArgumentException`。
