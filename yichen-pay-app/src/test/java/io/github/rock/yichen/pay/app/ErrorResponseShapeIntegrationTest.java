package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * 错误响应的形状（ADR 0191）：契约 {@code ErrorResponse} 把 {@code message} 列为必填，
 * 所以每条错误路径都必须真的返回它——包括 Spring 兜底的 404 / 405，以及原先落到
 * {@code /error} 的 {@code ResponseStatusException}。
 *
 * <p>前端 {@code errorMessage()} 按契约读 {@code data.message}，读不到就退化成 axios 的英文串，
 * 所以这里的断言是「有非空 message」，而不是只看状态码。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.console.admin.username=admin",
            "yichen.console.admin.password=admin-pass"
        })
class ErrorResponseShapeIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Pattern MESSAGE = Pattern.compile("\"message\"\\s*:\\s*\"([^\"]*)\"");

    @Autowired
    private TestRestTemplate rest;

    @Test
    @DisplayName("未映射路径的 404 也带 message（Spring 兜底出口被接管）")
    void unmappedPathCarriesMessage() {
        // 不能用 /nope：控制台 SPA 深链会把无扩展名的前端路由回退成 200 index.html；
        // /api/ 前缀被 SpaFallbackResourceResolver 显式排除，未匹配就是 404。
        ResponseEntity<String> response = rest.getForEntity("/api/nope-not-mapped", String.class);

        assertEquals(404, response.getStatusCode().value());
        assertTrue(messageOf(response).length() > 0, "兜底 404 必须带非空 message");
    }

    @Test
    @DisplayName("方法不支持的 405 也带 message")
    void methodNotAllowedCarriesMessage() {
        ResponseEntity<String> response = rest.getForEntity("/api/notifications/fake", String.class);

        assertEquals(405, response.getStatusCode().value());
        assertEquals("请求方法不支持", messageOf(response));
    }

    @Test
    @DisplayName("控制台 ResponseStatusException 的 404 带 reason，而不是 /error 原生体")
    void responseStatusExceptionCarriesReason() {
        Session session = login("admin", "admin-pass");

        ResponseEntity<String> response = get("/api/console/billing/subscriptions/SUB-NOT-EXIST", session);

        assertEquals(404, response.getStatusCode().value());
        assertEquals("订阅不存在", messageOf(response));
        assertFalse(response.getBody().contains("\"timestamp\""), "不应再落到 /error 原生体");
    }

    @Test
    @DisplayName("未登录访问控制台接口的 401 带 message")
    void unauthorizedCarriesMessage() {
        ResponseEntity<String> response = rest.getForEntity("/api/console/billing/subscriptions", String.class);

        assertEquals(401, response.getStatusCode().value());
        assertTrue(messageOf(response).length() > 0, "401 必须带非空 message");
    }

    private static String messageOf(ResponseEntity<String> response) {
        assertNotNull(response.getBody(), "错误响应必须有 body");
        Matcher matcher = MESSAGE.matcher(response.getBody());
        assertTrue(matcher.find(), "错误响应缺少 message 键: " + response.getBody());
        return matcher.group(1);
    }

    private ResponseEntity<String> get(String path, Session session) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(null, headers), String.class);
    }

    private Session login(String username, String password) {
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        String token = jsonField(csrf.getBody(), "token");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        headers.add("X-XSRF-TOKEN", token);

        ResponseEntity<String> response = rest.postForEntity(
                "/api/console/auth/login",
                new HttpEntity<>("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}", headers),
                String.class);
        collectCookies(response, cookies);
        return new Session(cookieHeader(cookies));
    }

    private static void collectCookies(ResponseEntity<?> response, Map<String, String> cookies) {
        List<String> setCookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        if (setCookies == null) {
            return;
        }
        for (String setCookie : setCookies) {
            String pair = setCookie.split(";", 2)[0];
            int idx = pair.indexOf('=');
            if (idx > 0) {
                cookies.put(pair.substring(0, idx), pair.substring(idx + 1));
            }
        }
    }

    private static String cookieHeader(Map<String, String> cookies) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : cookies.entrySet()) {
            if (!sb.isEmpty()) {
                sb.append("; ");
            }
            sb.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return sb.toString();
    }

    private static String jsonField(String body, String field) {
        Matcher matcher =
                Pattern.compile("\"" + field + "\"\\s*:\\s*\"([^\"]*)\"").matcher(body);
        assertTrue(matcher.find(), "响应里没有字段 " + field + ": " + body);
        return matcher.group(1);
    }

    private record Session(String cookieHeader) {}
}
