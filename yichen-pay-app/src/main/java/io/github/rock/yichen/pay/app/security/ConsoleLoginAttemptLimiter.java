package io.github.rock.yichen.pay.app.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 控制台登录失败次数限制：按来源 IP 统计窗口内的认证失败次数，达到阈值后在窗口结束前
 * 拒绝该 IP 的登录请求。登录成功或窗口过期即清零，不进入账号维度，避免他人恶意锁定账号。
 *
 * <p>单实例内存实现；多实例部署时各实例独立计数，全局限流由网关负责。
 */
@Component
public class ConsoleLoginAttemptLimiter {

    /** 单个 IP 在窗口内的失败次数记录。 */
    private record Attempts(Instant windowStart, int count) {}

    private final boolean enabled;
    private final int maxFailures;
    private final Duration window;
    private final int maxClients;
    private final Clock clock;
    private final ConcurrentHashMap<String, Attempts> attempts = new ConcurrentHashMap<>();

    public ConsoleLoginAttemptLimiter(
            @Value("${yichen.console-login-limit.enabled:true}") boolean enabled,
            @Value("${yichen.console-login-limit.max-failures:10}") int maxFailures,
            @Value("${yichen.console-login-limit.window-seconds:300}") long windowSeconds,
            @Value("${yichen.console-login-limit.max-clients:10000}") int maxClients,
            Clock clock) {
        this.enabled = enabled;
        this.maxFailures = Math.max(1, maxFailures);
        this.window = Duration.ofSeconds(Math.max(1, windowSeconds));
        this.maxClients = Math.max(1, maxClients);
        this.clock = clock;
    }

    /**
     * 登录前检查：该来源 IP 是否已被拒绝。超限时抛出
     * {@link LoginAttemptsExceededException}，携带建议的重试等待秒数。
     */
    public void ensureAllowed(String clientIp) {
        if (!enabled) {
            return;
        }
        String key = key(clientIp);
        Attempts current = attempts.get(key);
        if (current == null) {
            return;
        }
        Instant now = clock.instant();
        Instant expiresAt = current.windowStart().plus(window);
        if (!now.isBefore(expiresAt)) {
            attempts.remove(key, current);
            return;
        }
        if (current.count() >= maxFailures) {
            long retryAfter = Math.max(1, Duration.between(now, expiresAt).toSeconds());
            throw new LoginAttemptsExceededException(retryAfter);
        }
    }

    /** 记录一次认证失败；窗口已过期则从当前时刻重新计数。 */
    public void recordFailure(String clientIp) {
        if (!enabled) {
            return;
        }
        String key = key(clientIp);
        Instant now = clock.instant();
        purgeExpired(now);
        attempts.compute(key, (ignored, existing) -> {
            if (existing == null || !now.isBefore(existing.windowStart().plus(window))) {
                return new Attempts(now, 1);
            }
            return new Attempts(existing.windowStart(), existing.count() + 1);
        });
    }

    /** 认证成功后清零该 IP 的失败计数。 */
    public void reset(String clientIp) {
        attempts.remove(key(clientIp));
    }

    /** 清空全部计数，供测试与运维在进程内重置。 */
    public void resetAll() {
        attempts.clear();
    }

    private void purgeExpired(Instant now) {
        if (attempts.size() < maxClients) {
            return;
        }
        attempts.entrySet()
                .removeIf(entry -> !now.isBefore(entry.getValue().windowStart().plus(window)));
    }

    private static String key(String clientIp) {
        return clientIp == null || clientIp.isBlank() ? "unknown" : clientIp;
    }
}
