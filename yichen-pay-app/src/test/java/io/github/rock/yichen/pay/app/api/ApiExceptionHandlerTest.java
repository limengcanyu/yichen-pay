package io.github.rock.yichen.pay.app.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.github.rock.yichen.pay.core.port.ChannelException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    void channelErrorDoesNotLeakChannelResponseBody() {
        String rawChannelError =
                "Stripe 调用失败: 402 {\"error\":{\"code\":\"card_declined\",\"request_log_url\":\"https://stripe.internal/logs/req_123\"}}";

        ResponseEntity<Map<String, String>> response =
                handler.channelError(new ChannelException(rawChannelError, false));

        assertEquals(502, response.getStatusCode().value());
        String message = response.getBody().get("message");
        assertEquals("支付渠道暂时不可用，请稍后重试", message);
        assertFalse(message.contains("Stripe"));
        assertFalse(message.contains("card_declined"));
        assertFalse(message.contains("request_log_url"));
    }
}
