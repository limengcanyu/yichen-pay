package io.github.rock.yichen.pay.app.security;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** 单实例、按直接来源 IP 的业务接口令牌桶限流。 */
@Component
@ConditionalOnProperty(prefix = "yichen.rate-limit", name = "enabled", havingValue = "true")
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class RateLimitFilter extends OncePerRequestFilter {

    private static final List<String> LIMITED_PREFIXES = List.of(
            "/api/payments", "/api/reconciliation", "/api/dev");
    private static final long IDLE_NANOS = Duration.ofMinutes(5).toNanos();

    private final int requestsPerMinute;
    private final int maxClients;
    private final ConcurrentHashMap<String, TokenBucket> clients = new ConcurrentHashMap<>();
    private final Counter rejected;

    public RateLimitFilter(
            @Value("${yichen.rate-limit.requests-per-minute:120}") int requestsPerMinute,
            @Value("${yichen.rate-limit.max-clients:10000}") int maxClients,
            MeterRegistry registry) {
        this.requestsPerMinute = Math.max(1, requestsPerMinute);
        this.maxClients = Math.max(1, maxClients);
        this.rejected = Counter.builder("yichen.rate_limit.rejected")
                .description("业务接口被限流的请求数")
                .register(registry);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return LIMITED_PREFIXES.stream().noneMatch(prefix ->
                path.equals(prefix) || path.startsWith(prefix + "/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String client = request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
        if (!tryAcquire(client)) {
            rejected.increment();
            response.setStatus(429);
            response.setHeader("Retry-After", String.valueOf((long) Math.ceil(60.0 / requestsPerMinute)));
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType("application/json");
            response.getWriter().write("{\"message\":\"请求过于频繁，请稍后重试\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }

    private boolean tryAcquire(String client) {
        TokenBucket bucket = clients.get(client);
        if (bucket == null && clients.size() >= maxClients) {
            evictIdleBuckets();
            if (clients.size() >= maxClients) {
                return false;
            }
        }
        if (bucket == null) {
            bucket = clients.computeIfAbsent(client, ignored -> new TokenBucket(requestsPerMinute));
        }
        return bucket.tryAcquire();
    }

    private void evictIdleBuckets() {
        long cutoff = System.nanoTime() - IDLE_NANOS;
        clients.entrySet().removeIf(entry -> entry.getValue().lastUsedNanos < cutoff);
    }

    private static final class TokenBucket {
        private final int capacity;
        private double tokens;
        private long lastRefillNanos;
        private volatile long lastUsedNanos;

        private TokenBucket(int capacity) {
            this.capacity = capacity;
            this.tokens = capacity;
            this.lastRefillNanos = System.nanoTime();
            this.lastUsedNanos = lastRefillNanos;
        }

        private synchronized boolean tryAcquire() {
            long now = System.nanoTime();
            lastUsedNanos = now;
            double elapsed = Math.max(0, now - lastRefillNanos);
            tokens = Math.min(capacity, tokens + elapsed * (capacity / 60_000_000_000.0));
            lastRefillNanos = now;
            if (tokens < 1) {
                return false;
            }
            tokens -= 1;
            return true;
        }
    }
}
