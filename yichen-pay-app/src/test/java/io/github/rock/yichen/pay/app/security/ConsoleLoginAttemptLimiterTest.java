package io.github.rock.yichen.pay.app.security;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConsoleLoginAttemptLimiterTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));

    private ConsoleLoginAttemptLimiter limiter(int maxFailures, long windowSeconds, boolean enabled) {
        return new ConsoleLoginAttemptLimiter(enabled, maxFailures, windowSeconds, 100, clock);
    }

    @Test
    @DisplayName("失败次数达到阈值后拒绝登录并给出等待时间")
    void rejectsAfterMaxFailures() {
        ConsoleLoginAttemptLimiter limiter = limiter(3, 300, true);

        for (int i = 0; i < 3; i++) {
            assertDoesNotThrow(() -> limiter.ensureAllowed("10.0.0.1"));
            limiter.recordFailure("10.0.0.1");
        }

        LoginAttemptsExceededException ex =
                assertThrows(LoginAttemptsExceededException.class, () -> limiter.ensureAllowed("10.0.0.1"));
        assertTrue(ex.retryAfterSeconds() > 0);
        assertTrue(ex.getMessage().contains("登录失败次数过多"));
    }

    @Test
    @DisplayName("窗口过期后重新允许登录")
    void allowsAgainAfterWindowExpires() {
        ConsoleLoginAttemptLimiter limiter = limiter(2, 60, true);
        limiter.recordFailure("10.0.0.1");
        limiter.recordFailure("10.0.0.1");
        assertThrows(LoginAttemptsExceededException.class, () -> limiter.ensureAllowed("10.0.0.1"));

        clock.advance(Duration.ofSeconds(61));

        assertDoesNotThrow(() -> limiter.ensureAllowed("10.0.0.1"));
        limiter.recordFailure("10.0.0.1");
        assertDoesNotThrow(() -> limiter.ensureAllowed("10.0.0.1"));
    }

    @Test
    @DisplayName("登录成功后清零失败计数")
    void resetClearsFailures() {
        ConsoleLoginAttemptLimiter limiter = limiter(2, 300, true);
        limiter.recordFailure("10.0.0.1");
        limiter.recordFailure("10.0.0.1");

        limiter.reset("10.0.0.1");

        assertDoesNotThrow(() -> limiter.ensureAllowed("10.0.0.1"));
    }

    @Test
    @DisplayName("不同来源 IP 的失败计数互相隔离")
    void failuresAreIsolatedPerClient() {
        ConsoleLoginAttemptLimiter limiter = limiter(1, 300, true);
        limiter.recordFailure("10.0.0.1");

        assertThrows(LoginAttemptsExceededException.class, () -> limiter.ensureAllowed("10.0.0.1"));
        assertDoesNotThrow(() -> limiter.ensureAllowed("10.0.0.2"));
    }

    @Test
    @DisplayName("关闭开关后不再限制登录失败次数")
    void disabledLimiterNeverRejects() {
        ConsoleLoginAttemptLimiter limiter = limiter(1, 300, false);
        for (int i = 0; i < 100; i++) {
            limiter.recordFailure("10.0.0.1");
        }

        assertDoesNotThrow(() -> limiter.ensureAllowed("10.0.0.1"));
    }

    @Test
    @DisplayName("窗口内失败次数在过期前持续累计")
    void failuresAccumulateWithinWindow() {
        ConsoleLoginAttemptLimiter limiter = limiter(2, 60, true);
        limiter.recordFailure("10.0.0.1");
        clock.advance(Duration.ofSeconds(30));
        limiter.recordFailure("10.0.0.1");

        assertEquals(1, countRejections(limiter, "10.0.0.1"));
    }

    private static int countRejections(ConsoleLoginAttemptLimiter limiter, String clientIp) {
        try {
            limiter.ensureAllowed(clientIp);
            return 0;
        } catch (LoginAttemptsExceededException ex) {
            return 1;
        }
    }

    /** 可手动推进的时钟，避免测试依赖真实时间。 */
    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
