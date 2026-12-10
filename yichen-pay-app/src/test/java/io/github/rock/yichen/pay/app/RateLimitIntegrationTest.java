package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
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
            "yichen.rate-limit.enabled=true",
            "yichen.rate-limit.requests-per-minute=3",
            "yichen.rate-limit.max-clients=100",
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000"
        })
@Testcontainers
class RateLimitIntegrationTest {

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

    @Autowired
    private MeterRegistry meterRegistry;

    @Test
    @DisplayName("同一来源超过分钟额度返回 429 并记录指标，健康检查不受影响")
    void rejectsRequestsAboveLimitAndRecordsMetric() {
        Counter counter = meterRegistry.find("yichen.rate_limit.rejected").counter();
        double before = counter == null ? 0 : counter.count();

        for (int i = 0; i < 3; i++) {
            ResponseEntity<String> response = rest.getForEntity("/api/payments/PO-" + i, String.class);
            assertEquals(404, response.getStatusCode().value());
        }

        ResponseEntity<String> limited = rest.getForEntity("/api/payments/PO-limited", String.class);
        assertEquals(429, limited.getStatusCode().value());
        assertEquals("{\"message\":\"请求过于频繁，请稍后重试\"}", limited.getBody());
        assertEquals("20", limited.getHeaders().getFirst("Retry-After"));
        assertEquals(
                before + 1,
                meterRegistry.find("yichen.rate_limit.rejected").counter().count());

        ResponseEntity<String> health = rest.getForEntity("/actuator/health", String.class);
        assertEquals(200, health.getStatusCode().value());
    }
}
