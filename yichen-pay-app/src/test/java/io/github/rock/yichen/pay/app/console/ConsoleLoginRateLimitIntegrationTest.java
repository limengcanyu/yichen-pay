package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.security.ConsoleLoginAttemptLimiter;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.console.admin.username=admin",
            "yichen.console.admin.password=admin-pass",
            "yichen.console-login-limit.max-failures=2",
            "yichen.console-login-limit.window-seconds=300",
            "yichen.webhook.enabled=false",
            "yichen.webhook.alert-interval-ms=3600000",
            "yichen.webhook.alert-initial-delay-ms=3600000",
            "yichen.refund.recovery-initial-delay-ms=3600000"
        })
@Testcontainers
class ConsoleLoginRateLimitIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final String MERCHANT = "MRC-LOGIN";
    private static final String USERNAME = "login-user";
    private static final String PASSWORD = "login-pass";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ConsoleLoginAttemptLimiter limiter;

    @BeforeEach
    void seed() {
        limiter.resetAll();
        jdbc.sql("DELETE FROM app_user WHERE username = :username")
                .param("username", USERNAME)
                .update();
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, 'login', '登录限流商户', 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", MERCHANT)
                .update();
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES ('USR-LOGIN', :merchantId, :username, :passwordHash, 'MERCHANT_USER', true,
                                now(), now())
                        """)
                .param("merchantId", MERCHANT)
                .param("username", USERNAME)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("连续密码错误达到阈值后返回 429，正确密码也被拒绝")
    void blocksLoginAfterRepeatedFailures() {
        assertEquals(401, attempt(USERNAME, "wrong-password").getStatusCode().value());
        assertEquals(401, attempt(USERNAME, "wrong-password").getStatusCode().value());

        ResponseEntity<String> limited = attempt(USERNAME, "wrong-password");

        assertEquals(429, limited.getStatusCode().value());
        assertNotNull(limited.getHeaders().getFirst("Retry-After"));
        assertTrue(limited.getBody().contains("登录失败次数过多"));
        assertEquals(429, attempt(USERNAME, PASSWORD).getStatusCode().value());
    }

    @Test
    @DisplayName("登录成功后清零失败计数，后续错误密码仍返回 401")
    void successfulLoginClearsFailures() {
        assertEquals(401, attempt(USERNAME, "wrong-password").getStatusCode().value());
        assertEquals(200, attempt(USERNAME, PASSWORD).getStatusCode().value());

        assertEquals(401, attempt(USERNAME, "wrong-password").getStatusCode().value());
        assertEquals(401, attempt(USERNAME, "wrong-password").getStatusCode().value());
    }

    private ResponseEntity<String> attempt(String username, String password) {
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        headers.add("X-XSRF-TOKEN", jsonField(csrf.getBody(), "token"));

        return rest.postForEntity(
                "/api/console/auth/login",
                new HttpEntity<>("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}", headers),
                String.class);
    }

    private static void collectCookies(ResponseEntity<String> response, Map<String, String> cookies) {
        if (response.getHeaders().get(HttpHeaders.SET_COOKIE) == null) {
            return;
        }
        for (String setCookie : response.getHeaders().get(HttpHeaders.SET_COOKIE)) {
            String pair = setCookie.split(";", 2)[0];
            int eq = pair.indexOf('=');
            if (eq > 0) {
                cookies.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
        }
    }

    private static String cookieHeader(Map<String, String> cookies) {
        return cookies.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .reduce((left, right) -> left + "; " + right)
                .orElse("");
    }

    private static String jsonField(String body, String field) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(field) + "\"\\s*:\\s*\"([^\"]*)\"")
                .matcher(body);
        assertTrue(matcher.find(), "响应中缺少字段: " + field);
        return matcher.group(1);
    }
}
