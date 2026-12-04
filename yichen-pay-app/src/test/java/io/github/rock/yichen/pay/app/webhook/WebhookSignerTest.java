package io.github.rock.yichen.pay.app.webhook;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class WebhookSignerTest {

    private final WebhookSigner signer = new WebhookSigner();

    @Test
    @DisplayName("签名结果符合 HMAC-SHA256(timestamp.body) 的已知向量")
    void matchesKnownVector() {
        String signature = signer.sign("whsec_test", "1700000000",
                "{\"eventType\":\"payment.succeeded\"}");

        assertEquals("b3b3663c6336c4b449e85e3b673e3ddd2e3b500ddb1f04e7ac32f98b1087ccac", signature);
    }

    @Test
    @DisplayName("密钥、时间戳或报文变化都会改变签名")
    void changesWithInputs() {
        String base = signer.sign("whsec_test", "1700000000", "{}");

        assertNotEquals(base, signer.sign("whsec_other", "1700000000", "{}"));
        assertNotEquals(base, signer.sign("whsec_test", "1700000001", "{}"));
        assertNotEquals(base, signer.sign("whsec_test", "1700000000", "{\"a\":1}"));
    }
}
