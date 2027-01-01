package io.github.rock.yichen.pay.app.webhook;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.rock.yichen.pay.sdk.WebhookSignatureVerifier;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 服务端 {@link WebhookSigner} 与 SDK {@link WebhookSignatureVerifier} 的跨模块验签互通测试（ADR 0233）。
 *
 * <p>两侧各自维护同一套 HMAC 签名规则，单侧单元测试都用自己的 sign 生成再自己 verify；
 * 这里固定服务端签发、SDK 验签这一真实方向，并共享同一个已知向量，防止拼接方式或编码悄悄分叉。
 */
class WebhookSignatureInteropTest {

    private static final String SECRET = "whsec_test";
    private static final String TIMESTAMP = "1700000000";
    private static final String BODY = "{\"eventType\":\"payment.succeeded\"}";
    private static final String KNOWN_VECTOR = "b3b3663c6336c4b449e85e3b673e3ddd2e3b500ddb1f04e7ac32f98b1087ccac";
    private static final Instant SIGNED_AT = Instant.ofEpochSecond(Long.parseLong(TIMESTAMP));
    private static final Duration TOLERANCE = Duration.ofMinutes(5);

    private final WebhookSigner serverSigner = new WebhookSigner();

    @Test
    @DisplayName("服务端签名通过 SDK 验签并等于共享已知向量")
    void serverSignatureIsAcceptedBySdkVerifier() {
        String signature = serverSigner.sign(SECRET, TIMESTAMP, BODY);

        assertEquals(KNOWN_VECTOR, signature);
        WebhookSignatureVerifier.verify(SECRET, TIMESTAMP, BODY, "v1=" + signature, SIGNED_AT, TOLERANCE);
    }

    @Test
    @DisplayName("服务端与 SDK 对同一输入生成相同签名")
    void serverAndSdkSignersMatch() {
        String serverSignature = serverSigner.sign(SECRET, TIMESTAMP, BODY);
        String sdkSignature = WebhookSignatureVerifier.sign(SECRET, TIMESTAMP, BODY);

        assertEquals(KNOWN_VECTOR, serverSignature);
        assertEquals(serverSignature, sdkSignature);
    }

    @Test
    @DisplayName("SDK 拒绝服务端签名过的报文被篡改")
    void sdkRejectsTamperedBody() {
        String signature = "v1=" + serverSigner.sign(SECRET, TIMESTAMP, BODY);

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> WebhookSignatureVerifier.verify(SECRET, TIMESTAMP, BODY + " ", signature, SIGNED_AT, TOLERANCE));

        assertEquals("签名校验失败", ex.getMessage());
    }

    @Test
    @DisplayName("SDK 拒绝服务端签名超出时间窗口")
    void sdkRejectsExpiredServerSignature() {
        String signature = "v1=" + serverSigner.sign(SECRET, TIMESTAMP, BODY);

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> WebhookSignatureVerifier.verify(
                        SECRET, TIMESTAMP, BODY, signature, SIGNED_AT.plusSeconds(301), TOLERANCE));

        assertEquals("签名已过期", ex.getMessage());
    }
}
