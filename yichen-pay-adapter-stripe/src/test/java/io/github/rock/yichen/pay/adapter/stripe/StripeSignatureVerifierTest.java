package io.github.rock.yichen.pay.adapter.stripe;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StripeSignatureVerifierTest {

    private static final String SECRET = "whsec_test";
    private static final String PAYLOAD = "{\"id\":\"evt_1\"}";
    private static final Instant NOW = Instant.parse("2026-12-04T00:00:00Z");

    private final StripeSignatureVerifier verifier =
            new StripeSignatureVerifier(SECRET, Duration.ofSeconds(300));

    @Test
    @DisplayName("合法签名通过校验")
    void acceptsValidSignature() {
        assertDoesNotThrow(() -> verifier.verify(PAYLOAD, headerFor(NOW, PAYLOAD), NOW));
    }

    @Test
    @DisplayName("报文被篡改时校验失败")
    void rejectsTamperedPayload() {
        String header = headerFor(NOW, PAYLOAD);

        assertThrows(IllegalArgumentException.class,
                () -> verifier.verify("{\"id\":\"evt_2\"}", header, NOW));
    }

    @Test
    @DisplayName("时间戳超出容忍窗口时校验失败")
    void rejectsStaleTimestamp() {
        Instant old = NOW.minusSeconds(600);

        assertThrows(IllegalArgumentException.class,
                () -> verifier.verify(PAYLOAD, headerFor(old, PAYLOAD), NOW));
    }

    @Test
    @DisplayName("缺少签名头时校验失败")
    void rejectsMissingHeader() {
        assertThrows(IllegalArgumentException.class, () -> verifier.verify(PAYLOAD, null, NOW));
    }

    private String headerFor(Instant timestamp, String payload) {
        long seconds = timestamp.getEpochSecond();
        return "t=" + seconds + ",v1=" + StripeSignatureVerifier.hmacHex(SECRET, seconds + "." + payload);
    }
}
