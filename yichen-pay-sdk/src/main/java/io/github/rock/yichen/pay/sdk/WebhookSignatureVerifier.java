package io.github.rock.yichen.pay.sdk;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

/**
 * 出站 Webhook 签名校验工具，与服务端签名规则一致：
 * {@code X-Yichen-Signature: v1=hex(HMAC-SHA256(secret, timestamp + "." + body))}。
 */
public final class WebhookSignatureVerifier {

    private static final String PREFIX = "v1=";

    private WebhookSignatureVerifier() {
    }

    /** 生成签名，便于接收方集成测试。 */
    public static String sign(String secret, String timestamp, String body) {
        return HexFormat.of().formatHex(hmac(secret, timestamp + "." + body));
    }

    /**
     * 校验签名与时间戳窗口。失败时抛出 {@link IllegalArgumentException}。
     *
     * @param signatureHeader 形如 {@code v1=<hex>}，支持逗号分隔的多个值
     */
    public static void verify(String secret, String timestamp, String body, String signatureHeader,
                              Instant now, Duration tolerance) {
        requireText(secret, "secret");
        requireText(timestamp, "timestamp");
        requireText(signatureHeader, "signatureHeader");
        if (now == null || tolerance == null) {
            throw new IllegalArgumentException("now 与 tolerance 不能为空");
        }

        long signedAt;
        try {
            signedAt = Long.parseLong(timestamp);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("签名时间戳非法", ex);
        }
        if (Math.abs(now.getEpochSecond() - signedAt) > tolerance.toSeconds()) {
            throw new IllegalArgumentException("签名已过期");
        }

        byte[] expected = sign(secret, timestamp, body).getBytes(StandardCharsets.UTF_8);
        for (String part : signatureHeader.split(",")) {
            String value = part.trim();
            if (!value.startsWith(PREFIX)) {
                continue;
            }
            byte[] provided = value.substring(PREFIX.length()).getBytes(StandardCharsets.UTF_8);
            if (MessageDigest.isEqual(expected, provided)) {
                return;
            }
        }
        throw new IllegalArgumentException("签名校验失败");
    }

    private static byte[] hmac(String secret, String content) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(content.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("计算 HMAC 失败", ex);
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空");
        }
    }
}
