package io.github.rock.yichen.pay.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WebhookSignatureVerifierTest {

    private static final String SECRET = "whsec_test";
    private static final String TIMESTAMP = "1796370000";
    private static final String BODY = "{\"eventType\":\"payment.succeeded\"}";

    @Test
    @DisplayName("合法签名通过校验")
    void validSignaturePasses() {
        String signature = "v1=" + WebhookSignatureVerifier.sign(SECRET, TIMESTAMP, BODY);

        WebhookSignatureVerifier.verify(
                SECRET,
                TIMESTAMP,
                BODY,
                signature,
                Instant.ofEpochSecond(Long.parseLong(TIMESTAMP)),
                Duration.ofMinutes(5));
    }

    @Test
    @DisplayName("报文被篡改时校验失败")
    void tamperedBodyFails() {
        String signature = "v1=" + WebhookSignatureVerifier.sign(SECRET, TIMESTAMP, BODY);

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> WebhookSignatureVerifier.verify(
                        SECRET,
                        TIMESTAMP,
                        BODY + " ",
                        signature,
                        Instant.ofEpochSecond(Long.parseLong(TIMESTAMP)),
                        Duration.ofMinutes(5)));
        assertEquals("签名校验失败", ex.getMessage());
    }

    @Test
    @DisplayName("超出时间窗口的签名被拒绝")
    void expiredTimestampFails() {
        String signature = "v1=" + WebhookSignatureVerifier.sign(SECRET, TIMESTAMP, BODY);

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> WebhookSignatureVerifier.verify(
                        SECRET,
                        TIMESTAMP,
                        BODY,
                        signature,
                        Instant.ofEpochSecond(Long.parseLong(TIMESTAMP) + 301),
                        Duration.ofMinutes(5)));
        assertEquals("签名已过期", ex.getMessage());
    }

    @Test
    @DisplayName("密钥错误时校验失败")
    void wrongSecretFails() {
        String signature = "v1=" + WebhookSignatureVerifier.sign("another", TIMESTAMP, BODY);

        assertThrows(
                IllegalArgumentException.class,
                () -> WebhookSignatureVerifier.verify(
                        SECRET,
                        TIMESTAMP,
                        BODY,
                        signature,
                        Instant.ofEpochSecond(Long.parseLong(TIMESTAMP)),
                        Duration.ofMinutes(5)));
    }

    @Test
    @DisplayName("多值签名头中命中任一 v1 即通过")
    void picksMatchingValueFromMultipleSignatures() {
        String valid = "v1=" + WebhookSignatureVerifier.sign(SECRET, TIMESTAMP, BODY);

        WebhookSignatureVerifier.verify(
                SECRET,
                TIMESTAMP,
                BODY,
                "v0=deadbeef," + valid,
                Instant.ofEpochSecond(Long.parseLong(TIMESTAMP)),
                Duration.ofMinutes(5));
    }
}
