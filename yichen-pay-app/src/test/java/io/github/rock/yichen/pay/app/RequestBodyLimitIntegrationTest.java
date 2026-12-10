package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.security.max-request-body-bytes=256",
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000"
        })
@Testcontainers
class RequestBodyLimitIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private TestRestTemplate rest;

    @LocalServerPort
    private int port;

    @Test
    @DisplayName("Content-Length 超过上限时解析前返回 413")
    void knownOversizedBodyIsRejected() {
        ResponseEntity<String> response =
                rest.postForEntity("/api/payments", new HttpEntity<>(largeBody(), jsonHeaders()), String.class);

        assertEquals(413, response.getStatusCode().value());
        assertEquals("{\"message\":\"请求体超过允许大小\"}", response.getBody());
    }

    @Test
    @DisplayName("chunked 请求实际读取超过上限时返回 413")
    void chunkedOversizedBodyIsRejected() throws Exception {
        byte[] bytes = largeBody().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/payments"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes)))
                .build();

        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(413, response.statusCode());
        assertEquals("{\"message\":\"请求体超过允许大小\"}", response.body());
    }

    @Test
    @DisplayName("小于上限的合法请求仍正常创建支付")
    void smallBodyStillWorks() {
        String idempotencyKey = "small-" + UUID.randomUUID();
        String body = "{\"merchantOrderNo\":\"M-small\",\"amountMinor\":100,\"currency\":\"CNY\","
                + "\"subject\":\"测试\",\"idempotencyKey\":\"" + idempotencyKey + "\"}";

        ResponseEntity<String> response =
                rest.postForEntity("/api/payments", new HttpEntity<>(body, jsonHeaders()), String.class);

        assertEquals(201, response.getStatusCode().value());
    }

    @Test
    @DisplayName("未超长的错误 JSON 返回 400 而非 413")
    void malformedJsonRemainsBadRequest() {
        ResponseEntity<String> response =
                rest.postForEntity("/api/payments", new HttpEntity<>("{bad", jsonHeaders()), String.class);

        assertEquals(400, response.getStatusCode().value());
        assertEquals("{\"message\":\"请求体格式错误\"}", response.getBody());
    }

    private static String largeBody() {
        return "{\"merchantOrderNo\":\"M-large\",\"amountMinor\":100,\"currency\":\"CNY\"," + "\"subject\":\""
                + "x".repeat(1024) + "\",\"idempotencyKey\":\"large-1\"}";
    }

    private static HttpHeaders jsonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }
}
