package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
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
            "yichen.webhook.enabled=false",
            "yichen.webhook.alert-interval-ms=3600000",
            "yichen.webhook.alert-initial-delay-ms=3600000",
            "yichen.refund.recovery-initial-delay-ms=3600000"
        })
@Testcontainers
class ConsoleSessionSecurityIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final String MERCHANT = "MRC-SESSION";
    private static final String USERNAME = "session-user";
    private static final String PASSWORD = "session-pass";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void seed() {
        jdbc.sql("DELETE FROM app_user WHERE username = :username")
                .param("username", USERNAME)
                .update();
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, 'session', '会话测试商户', 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", MERCHANT)
                .update();
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES ('USR-SESSION', :merchantId, :username, :passwordHash, 'MERCHANT_USER', true,
                                now(), now())
                        """)
                .param("merchantId", MERCHANT)
                .param("username", USERNAME)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("登录换发会话 ID，会话与 CSRF Cookie 带 HttpOnly 与 SameSite")
    void loginRotatesSessionAndHardensCookies() {
        Map<String, String> cookies = new HashMap<>();
        String csrfToken = fetchCsrf(cookies);
        assertTrue(setCookieContains(cookies, "XSRF-TOKEN", "SameSite=Lax"));

        ResponseEntity<String> firstLogin = login(USERNAME, PASSWORD, csrfToken, cookies);
        assertEquals(200, firstLogin.getStatusCode().value());
        String firstSessionId = cookies.get("JSESSIONID");
        assertNotNull(firstSessionId);
        List<String> sessionCookieHeaders = setCookieHeaders(firstLogin, "JSESSIONID");
        assertTrue(sessionCookieHeaders.stream().anyMatch(header -> header.contains("HttpOnly")));
        assertTrue(sessionCookieHeaders.stream().anyMatch(header -> header.contains("SameSite=Lax")));
        assertFalse(sessionCookieHeaders.stream().anyMatch(header -> header.contains("Secure")));

        String refreshedToken = fetchCsrf(cookies);
        ResponseEntity<String> secondLogin = login(USERNAME, PASSWORD, refreshedToken, cookies);

        assertEquals(200, secondLogin.getStatusCode().value());
        assertNotEquals(firstSessionId, cookies.get("JSESSIONID"), "登录后应换发会话 ID");
    }

    private String fetchCsrf(Map<String, String> cookies) {
        HttpHeaders headers = new HttpHeaders();
        if (!cookies.isEmpty()) {
            headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        }
        ResponseEntity<String> response = rest.exchange(
                "/api/console/auth/csrf",
                org.springframework.http.HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class);
        collectCookies(response, cookies);
        return jsonField(response.getBody(), "token");
    }

    private ResponseEntity<String> login(
            String username, String password, String csrfToken, Map<String, String> cookies) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        headers.add("X-XSRF-TOKEN", csrfToken);
        ResponseEntity<String> response = rest.postForEntity(
                "/api/console/auth/login",
                new HttpEntity<>("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}", headers),
                String.class);
        collectCookies(response, cookies);
        return response;
    }

    private static List<String> setCookieHeaders(ResponseEntity<String> response, String cookieName) {
        List<String> setCookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        if (setCookies == null) {
            return List.of();
        }
        return setCookies.stream()
                .filter(header -> header.startsWith(cookieName + "="))
                .toList();
    }

    private static boolean setCookieContains(Map<String, String> cookies, String cookieName, String expected) {
        return cookies.containsKey(cookieName)
                && cookies.get(cookieName + ".attributes").contains(expected);
    }

    private static void collectCookies(ResponseEntity<String> response, Map<String, String> cookies) {
        List<String> setCookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        if (setCookies == null) {
            return;
        }
        for (String setCookie : setCookies) {
            String[] parts = setCookie.split(";");
            int eq = parts[0].indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = parts[0].substring(0, eq);
            String value = parts[0].substring(eq + 1);
            if (value.isEmpty()) {
                cookies.remove(name);
                cookies.remove(name + ".attributes");
            } else {
                cookies.put(name, value);
                cookies.put(name + ".attributes", setCookie);
            }
        }
    }

    private static String cookieHeader(Map<String, String> cookies) {
        return cookies.entrySet().stream()
                .filter(entry -> !entry.getKey().endsWith(".attributes"))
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
