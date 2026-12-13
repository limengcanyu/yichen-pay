package io.github.rock.yichen.pay.adapter.stripe;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 校验 Stripe Webhook 签名。
 * <p>
 * 签名串为 {@code t=<时间戳>,v1=<hex>}，待签内容为 {@code 时间戳 + "." + 原始报文}。
 */
public final class StripeSignatureVerifier {

    private static final String HMAC_ALGORITHM = "HmacSHA256";

    /** Stripe Webhook 签名密钥，用于计算 HMAC。 */
    private final String webhookSecret;
    /** 允许的时间戳偏差，超出视为重放攻击。 */
    private final Duration tolerance;

    public StripeSignatureVerifier(String webhookSecret, Duration tolerance) {
        if (webhookSecret == null || webhookSecret.isBlank()) {
            throw new IllegalArgumentException("webhookSecret 不能为空");
        }
        this.webhookSecret = webhookSecret;
        this.tolerance = tolerance;
    }

    public void verify(String payload, String signatureHeader, Instant now) {
        if (signatureHeader == null || signatureHeader.isBlank()) {
            throw new IllegalArgumentException("缺少 Stripe-Signature 头");
        }

        String timestamp = null;
        List<String> signatures = new ArrayList<>();
        for (String part : signatureHeader.split(",")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length != 2) {
                continue;
            }
            if ("t".equals(kv[0])) {
                timestamp = kv[1];
            } else if ("v1".equals(kv[0])) {
                signatures.add(kv[1]);
            }
        }

        if (timestamp == null || signatures.isEmpty()) {
            throw new IllegalArgumentException("Stripe-Signature 格式非法");
        }

        long signedAt;
        try {
            signedAt = Long.parseLong(timestamp);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Stripe-Signature 时间戳非法", ex);
        }

        if (Math.abs(now.getEpochSecond() - signedAt) > tolerance.toSeconds()) {
            throw new IllegalArgumentException("Stripe-Signature 已过期");
        }

        byte[] expected = hmacHex(webhookSecret, timestamp + "." + payload).getBytes(StandardCharsets.UTF_8);
        boolean matched = signatures.stream()
                .anyMatch(signature -> MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8)));
        if (!matched) {
            throw new IllegalArgumentException("Stripe-Signature 校验失败");
        }
    }

    static String hmacHex(String secret, String content) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return HexFormat.of().formatHex(mac.doFinal(content.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("计算 HMAC 失败", ex);
        }
    }
}
