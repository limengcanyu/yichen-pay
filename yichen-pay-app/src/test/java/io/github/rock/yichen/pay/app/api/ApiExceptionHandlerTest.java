package io.github.rock.yichen.pay.app.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.github.rock.yichen.pay.core.port.ChannelException;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    @DisplayName("ResponseStatusException 保留状态码并带上 reason，不再落到 /error 原生体")
    void statusExceptionKeepsStatusAndReason() {
        ResponseEntity<Map<String, String>> response =
                handler.statusException(new ResponseStatusException(HttpStatus.NOT_FOUND, "订阅不存在"));

        assertEquals(404, response.getStatusCode().value());
        assertEquals("订阅不存在", response.getBody().get("message"));
    }

    @Test
    @DisplayName("ResponseStatusException 没有 reason 时给中文默认，不回显英文 status text")
    void statusExceptionFallsBackToChineseDefault() {
        ResponseEntity<Map<String, String>> response =
                handler.statusException(new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS));

        assertEquals(429, response.getStatusCode().value());
        assertEquals("请求过于频繁，请稍后重试", response.getBody().get("message"));
    }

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
